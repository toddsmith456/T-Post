package social.tbone.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.time.Instant

/**
 * Parses Bluesky AT Protocol public AppView JSON responses:
 *  - `GET https://public.api.bsky.app/xrpc/app.bsky.actor.getProfile?actor=<actor>`
 *  - `GET https://public.api.bsky.app/xrpc/app.bsky.feed.getAuthorFeed?actor=<actor>&limit=25&filter=posts_with_replies`
 *
 * Handles:
 *  - Profile display name, bio, avatar, banner
 *  - Multi-image embeds (`app.bsky.embed.images#view` & `recordWithMedia#view`)
 *  - External link cards (`app.bsky.embed.external#view`)
 *  - Quoted posts (`app.bsky.embed.record#view` & `recordWithMedia#view`)
 *  - Rich-text link facets (replacing truncated display URLs with full URIs)
 *  - Author self-replies (attached as [FacebookPinnedCommentData] so follow-up
 *    links/continuations by the same account are bridged as NIP-10 replies!)
 *
 * Pure Kotlin (no android.* dependencies) for full JVM unit testing.
 */
object BlueskyBridgeParser {

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(
        profileJson: String,
        feedJson: String,
        canonicalUrl: String,
    ): FacebookProfileData {
        val profileObj = lenientJson.parseToJsonElement(profileJson).jsonObject
        val did = profileObj.str("did")?.trim().orEmpty()
        val handle = profileObj.str("handle")?.trim().orEmpty()
        val name = profileObj.str("displayName")?.trim()?.takeIf { it.isNotEmpty() }
            ?: handle.takeIf { it.isNotEmpty() }
            ?: "Bluesky User"
        val bio = profileObj.str("description")?.trim().orEmpty()
        val avatarUrl = profileObj.str("avatar")?.takeIf { it.startsWith("http") }
        val bannerUrl = profileObj.str("banner")?.takeIf { it.startsWith("http") }

        val feedObj = lenientJson.parseToJsonElement(feedJson).jsonObject
        val feedItems = feedObj["feed"] as? JsonArray ?: JsonArray(emptyList())

        val topPostsByUri = LinkedHashMap<String, FacebookPostData>()
        val selfRepliesByRootUri = LinkedHashMap<String, MutableList<ParsedSelfReply>>()

        for (elem in feedItems) {
            val item = elem as? JsonObject ?: continue
            // Skip reposts of other people's posts.
            if (item["reason"] is JsonObject) continue

            val postObj = item["post"] as? JsonObject ?: continue
            val postAuthor = postObj["author"] as? JsonObject ?: continue
            val postAuthorDid = postAuthor.str("did").orEmpty()
            if (did.isNotBlank() && postAuthorDid.isNotBlank() && postAuthorDid != did) continue

            val uri = postObj.str("uri") ?: continue
            val record = postObj["record"] as? JsonObject ?: continue
            val createdAtSec = parseIsoSeconds(record.str("createdAt")) ?: continue
            val rkey = uri.substringAfterLast('/')
            val postHandle = postAuthor.str("handle")?.takeIf { it.isNotBlank() } ?: handle
            val permalink = if (postHandle.isNotBlank() && rkey.isNotBlank()) {
                "https://bsky.app/profile/$postHandle/post/$rkey"
            } else {
                canonicalUrl
            }

            val rawText = record.str("text").orEmpty()
            val facetUrls = extractFacetUrls(record["facets"] as? JsonArray)
            val expandedText = expandTruncatedLinks(rawText, facetUrls)

            val embed = postObj["embed"] as? JsonObject
            val mediaInfo = extractEmbedInfo(embed, permalink)

            val replyObj = item["reply"] as? JsonObject
            val recordReply = record["reply"] as? JsonObject
            if (replyObj != null || recordReply != null) {
                // Only capture self-replies where the author is replying to their own post/thread.
                val rootPost = replyObj?.get("root") as? JsonObject
                val parentPost = replyObj?.get("parent") as? JsonObject
                val rootAuthorDid = (rootPost?.get("author") as? JsonObject)?.str("did")
                val parentAuthorDid = (parentPost?.get("author") as? JsonObject)?.str("did")
                val rootUri = rootPost?.str("uri")
                    ?: (recordReply?.get("root") as? JsonObject)?.str("uri")

                val isSelfThread = !rootUri.isNullOrBlank() &&
                    (did.isBlank() || rootAuthorDid == did || rootUri.startsWith("at://$did/")) &&
                    (did.isBlank() || parentAuthorDid == null || parentAuthorDid == did)

                if (isSelfThread) {
                    val allUrls = LinkedHashSet<String>().apply {
                        addAll(facetUrls)
                        mediaInfo.linkUrl?.let { add(it) }
                    }
                    selfRepliesByRootUri.getOrPut(rootUri!!) { mutableListOf() } += ParsedSelfReply(
                        rkey = rkey,
                        createdAtSec = createdAtSec,
                        text = expandedText.trim(),
                        urls = allUrls.toList(),
                        imageUrls = mediaInfo.imageUrls,
                        videos = mediaInfo.videos,
                        permalink = permalink,
                    )
                }
                continue
            }

            // Append any facet URLs that were linkified on anchor text (e.g. "read more")
            val missingFacetUrls = facetUrls.filter { url ->
                !expandedText.contains(url, ignoreCase = true) && url != mediaInfo.linkUrl
            }
            val finalText = buildString {
                append(expandedText.trim())
                if (missingFacetUrls.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append(missingFacetUrls.joinToString("\n"))
                }
            }.trim()

            val fp = computeFingerprint("bsky", did.ifBlank { handle }, rkey)
            val post = FacebookPostData(
                fingerprint = fp,
                postId = rkey,
                createdAtSec = createdAtSec,
                text = finalText,
                sharedAuthor = mediaInfo.quotedAuthor,
                sharedText = mediaInfo.quotedText,
                linkTitle = mediaInfo.linkTitle,
                linkUrl = mediaInfo.linkUrl,
                permalinkUrl = permalink,
                imageUrls = mediaInfo.imageUrls,
                videos = mediaInfo.videos,
            )
            if (post.hasPublishableContent) {
                topPostsByUri[uri] = post
            }
        }

        // Attach the earliest (or link-bearing) author self-reply onto its root post.
        val resolvedPosts = topPostsByUri.map { (uri, post) ->
            val replies = selfRepliesByRootUri[uri].orEmpty().sortedBy { it.createdAtSec }
            val bestReply = replies.firstOrNull { it.urls.isNotEmpty() } ?: replies.firstOrNull()
            if (bestReply != null) {
                val comment = FacebookPinnedCommentData(
                    fingerprint = computeFingerprint("bsky-reply", did.ifBlank { handle }, bestReply.rkey),
                    commentId = bestReply.rkey,
                    authorName = name,
                    authorId = did.takeIf { it.isNotBlank() },
                    createdAtSec = bestReply.createdAtSec,
                    text = bestReply.text,
                    extractedUrls = bestReply.urls,
                    imageUrls = bestReply.imageUrls,
                    videos = bestReply.videos,
                    isExplicitlyPinned = true,
                )
                if (comment.hasPublishableContent) post.copy(pinnedComment = comment) else post
            } else {
                post
            }
        }.sortedByDescending { it.createdAtSec }

        val resolvedCanonical = if (handle.isNotBlank()) "https://bsky.app/profile/$handle" else canonicalUrl
        return FacebookProfileData(
            canonicalUrl = resolvedCanonical,
            pageId = did.takeIf { it.isNotBlank() },
            name = name,
            bio = bio,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            posts = resolvedPosts,
        )
    }

    // ── Internals ────────────────────────────────────────────────────────────

    private data class ParsedSelfReply(
        val rkey: String,
        val createdAtSec: Long,
        val text: String,
        val urls: List<String>,
        val imageUrls: List<String>,
        val videos: List<BridgeVideoAttachment> = emptyList(),
        val permalink: String? = null,
    )

    private data class EmbedInfo(
        val imageUrls: List<String> = emptyList(),
        val videos: List<BridgeVideoAttachment> = emptyList(),
        val linkTitle: String? = null,
        val linkUrl: String? = null,
        val quotedAuthor: String? = null,
        val quotedText: String? = null,
    )

    private fun extractEmbedInfo(embed: JsonObject?, postPermalink: String? = null): EmbedInfo {
        if (embed == null) return EmbedInfo()
        val images = LinkedHashSet<String>()
        val videos = mutableListOf<BridgeVideoAttachment>()
        var linkTitle: String? = null
        var linkUrl: String? = null
        var quotedAuthor: String? = null
        var quotedText: String? = null

        fun parseImagesObj(obj: JsonObject?) {
            val arr = obj?.get("images") as? JsonArray ?: return
            for (imgElem in arr) {
                val imgObj = imgElem as? JsonObject ?: continue
                val url = imgObj.str("fullsize") ?: imgObj.str("thumb")
                if (!url.isNullOrBlank() && url.startsWith("http")) images += url
            }
        }

        fun parseExternalObj(obj: JsonObject?) {
            val ext = obj?.get("external") as? JsonObject ?: return
            linkUrl = ext.str("uri")?.takeIf { it.startsWith("http") }
            linkTitle = ext.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            if (images.isEmpty()) {
                ext.str("thumb")?.takeIf { it.startsWith("http") }?.let { images += it }
            }
        }

        fun parseRecordObj(obj: JsonObject?) {
            val rec = (obj?.get("record") as? JsonObject) ?: return
            val innerRec = (rec["record"] as? JsonObject) ?: rec
            val authorObj = innerRec["author"] as? JsonObject
            quotedAuthor = authorObj?.str("displayName")?.takeIf { it.isNotBlank() }
                ?: authorObj?.str("handle")?.takeIf { it.isNotBlank() }
            val valueObj = innerRec["value"] as? JsonObject
            quotedText = valueObj?.str("text")?.trim()?.takeIf { it.isNotEmpty() }
        }

        when (embed.str("\$type").orEmpty()) {
            "app.bsky.embed.images#view" -> parseImagesObj(embed)
            "app.bsky.embed.external#view" -> parseExternalObj(embed)
            "app.bsky.embed.record#view" -> parseRecordObj(embed)
            "app.bsky.embed.recordWithMedia#view" -> {
                val media = embed["media"] as? JsonObject
                parseImagesObj(media)
                parseExternalObj(media)
                parseRecordObj(embed)
            }
            "app.bsky.embed.video#view" -> {
                // The poster frame used to be uploaded as if it were the post's
                // photo, which is why bridged Bluesky clips arrived as stills.
                // The playable stream is an HLS playlist that yt-dlp resolves
                // from the post's own bsky.app permalink.
                val poster = embed.str("thumbnail")?.takeIf { it.startsWith("http") }
                val direct = embed.str("playlist")?.takeIf { it.startsWith("http") }
                val aspect = embed["aspectRatio"] as? JsonObject
                val width = aspect?.numInt("width")
                val height = aspect?.numInt("height")
                if (postPermalink != null || direct != null) {
                    videos += BridgeVideoAttachment(
                        pageUrl = postPermalink,
                        directUrl = direct,
                        thumbnailUrl = poster,
                        width = width,
                        height = height,
                    )
                } else if (poster != null) {
                    // No post URL and no stream: keep the poster rather than
                    // dropping the media entirely.
                    images += poster
                }
            }
        }

        return EmbedInfo(
            imageUrls = images.toList(),
            videos = videos.toList(),
            linkTitle = linkTitle,
            linkUrl = linkUrl,
            quotedAuthor = quotedAuthor,
            quotedText = quotedText,
        )
    }

    private fun extractFacetUrls(facets: JsonArray?): List<String> {
        if (facets == null) return emptyList()
        val urls = LinkedHashSet<String>()
        for (f in facets) {
            val fObj = f as? JsonObject ?: continue
            val features = fObj["features"] as? JsonArray ?: continue
            for (feat in features) {
                val featObj = feat as? JsonObject ?: continue
                if (featObj.str("\$type") == "app.bsky.richtext.facet#link") {
                    featObj.str("uri")?.takeIf { it.startsWith("http") }?.let { urls += it }
                }
            }
        }
        return urls.toList()
    }

    private fun expandTruncatedLinks(text: String, facetUrls: List<String>): String {
        if (facetUrls.isEmpty() || !text.contains("...")) return text
        var out = text
        for (url in facetUrls) {
            val stripped = url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            val prefix = stripped.take(18)
            if (prefix.length >= 10) {
                val regex = Regex(Regex.escape(prefix) + """[^\s]*\.\.\.""")
                out = regex.replaceFirst(out, url)
            }
        }
        return out
    }

    private fun parseIsoSeconds(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso.trim()).epochSecond }.getOrNull()
    }

    private fun computeFingerprint(prefix: String, scope: String, id: String): String {
        val raw = "$prefix|${scope.lowercase()}|$id"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.numInt(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.contentOrNull?.toDoubleOrNull()?.toInt()
    }
}
