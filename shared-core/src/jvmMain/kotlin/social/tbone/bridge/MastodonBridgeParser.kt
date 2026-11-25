package social.tbone.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Parses Mastodon & Fediverse public accounts and statuses:
 *  - Primary: Mastodon REST API (`GET /api/v1/accounts/lookup?acct=<user>` +
 *    `GET /api/v1/accounts/<id>/statuses?exclude_reblogs=true&limit=25`)
 *  - Fallback: Native RSS/Atom XML (`https://<host>/@<user>.rss`) for servers
 *    that disable unauthenticated REST endpoints or run non-Mastodon software
 *    (Pleroma, Akkoma, GoToSocial, Pixelfed, etc.)
 *
 * Also bridges Threads accounts that enabled ActivityPub/Fediverse sharing
 * (e.g. `@user@threads.net`).
 *
 * Pure Kotlin (no android.* dependencies) for full JVM unit testing.
 */
object MastodonBridgeParser {

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parseApiResponses(
        accountJson: String,
        statusesJson: String,
        handle: SocialBridgeUrlNormalizer.MastodonHandle,
    ): FacebookProfileData {
        val accObj = lenientJson.parseToJsonElement(accountJson).jsonObject
        val accountId = accObj.str("id")?.trim().orEmpty()
        val displayName = accObj.str("display_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: accObj.str("username")?.trim()?.takeIf { it.isNotEmpty() }
            ?: handle.username
        val bio = htmlToPlainText(accObj.str("note").orEmpty())
        val avatarUrl = (accObj.str("avatar_static") ?: accObj.str("avatar"))
            ?.takeIf { it.startsWith("http") && !it.endsWith("/missing.png") }
        val bannerUrl = (accObj.str("header_static") ?: accObj.str("header"))
            ?.takeIf { it.startsWith("http") && !it.endsWith("/missing.png") }

        val statuses = lenientJson.parseToJsonElement(statusesJson).jsonArray
        val topPostsById = LinkedHashMap<String, FacebookPostData>()
        val selfRepliesByParentId = LinkedHashMap<String, MutableList<ParsedSelfReply>>()

        for (elem in statuses) {
            val st = elem as? JsonObject ?: continue
            // Skip boosts / reblogs.
            if (st["reblog"] is JsonObject) continue

            val statusId = st.str("id") ?: continue
            val createdAtSec = parseIsoSeconds(st.str("created_at")) ?: continue
            val contentText = htmlToPlainText(st.str("content").orEmpty())
            val cw = st.str("spoiler_text")?.trim()?.takeIf { it.isNotEmpty() }
            val permalink = st.str("url")?.takeIf { it.startsWith("http") } ?: handle.canonicalUrl

            val images = LinkedHashSet<String>()
            val videos = mutableListOf<BridgeVideoAttachment>()
            val mediaArr = st["media_attachments"] as? JsonArray
            if (mediaArr != null) {
                for (m in mediaArr) {
                    val mObj = m as? JsonObject ?: continue
                    val type = mObj.str("type").orEmpty().lowercase()
                    val preview = mObj.str("preview_url")?.takeIf { it.startsWith("http") }
                    when (type) {
                        "image" -> {
                            val url = mObj.str("url") ?: preview
                            if (!url.isNullOrBlank() && url.startsWith("http")) images += url
                        }
                        // Mastodon serves `video` and `gifv` as a plain MP4, so no
                        // yt-dlp round-trip is needed — but it is a video, not a
                        // photo, and used to be dropped (video) or flattened to
                        // its poster (gifv).
                        "video", "gifv", "audio" -> {
                            val url = mObj.str("url")?.takeIf { it.startsWith("http") }
                            if (url != null) {
                                val meta = mObj["meta"] as? JsonObject
                                val original = meta?.get("original") as? JsonObject
                                videos += BridgeVideoAttachment(
                                    directUrl = url,
                                    pageUrl = permalink,
                                    thumbnailUrl = preview,
                                    durationSeconds = (meta?.numDouble("duration"))?.toLong(),
                                    width = original?.numInt("width") ?: meta?.numInt("width"),
                                    height = original?.numInt("height") ?: meta?.numInt("height"),
                                )
                            } else if (preview != null) {
                                images += preview
                            }
                        }
                    }
                }
            }

            val card = st["card"] as? JsonObject
            val cardUrl = card?.str("url")?.takeIf { it.startsWith("http") }
            val cardTitle = card?.str("title")?.trim()?.takeIf { it.isNotEmpty() }

            val inReplyToId = st.str("in_reply_to_id")
            val inReplyToAccountId = st.str("in_reply_to_account_id")
            if (!inReplyToId.isNullOrBlank()) {
                // Capture author self-replies (thread continuations / link in reply), skip replies to others.
                if (accountId.isNotBlank() && inReplyToAccountId == accountId) {
                    val urls = LinkedHashSet<String>().apply {
                        extractInlineUrls(contentText).forEach { add(it) }
                        if (cardUrl != null) add(cardUrl)
                    }
                    selfRepliesByParentId.getOrPut(inReplyToId) { mutableListOf() } += ParsedSelfReply(
                        statusId = statusId,
                        createdAtSec = createdAtSec,
                        text = contentText,
                        urls = urls.toList(),
                        imageUrls = images.toList(),
                        videos = videos.toList(),
                    )
                }
                continue
            }

            val fp = computeFingerprint("masto", "${handle.instanceHost}/${handle.username}", statusId)
            val post = FacebookPostData(
                fingerprint = fp,
                postId = statusId,
                createdAtSec = createdAtSec,
                text = contentText,
                linkTitle = cardTitle,
                linkUrl = cardUrl,
                contentWarning = cw,
                permalinkUrl = permalink,
                imageUrls = images.toList(),
                videos = videos.toList(),
            )
            if (post.hasPublishableContent) {
                topPostsById[statusId] = post
            }
        }

        val resolvedPosts = topPostsById.map { (statusId, post) ->
            val replies = selfRepliesByParentId[statusId].orEmpty().sortedBy { it.createdAtSec }
            val bestReply = replies.firstOrNull { it.urls.isNotEmpty() } ?: replies.firstOrNull()
            if (bestReply != null) {
                val comment = FacebookPinnedCommentData(
                    fingerprint = computeFingerprint("masto-reply", "${handle.instanceHost}/${handle.username}", bestReply.statusId),
                    commentId = bestReply.statusId,
                    authorName = displayName,
                    authorId = accountId.takeIf { it.isNotBlank() },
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

        return FacebookProfileData(
            canonicalUrl = handle.canonicalUrl,
            pageId = accountId.takeIf { it.isNotBlank() },
            name = displayName,
            bio = bio,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            posts = resolvedPosts,
        )
    }

    /**
     * Fallback parser for standard Mastodon/Fediverse RSS feeds (`/@user.rss`).
     */
    fun parseRssFallback(
        rssXml: String,
        handle: SocialBridgeUrlNormalizer.MastodonHandle,
    ): FacebookProfileData? {
        if (!rssXml.contains("<item", ignoreCase = true) && !rssXml.contains("<channel", ignoreCase = true)) {
            return null
        }
        val channelHeader = rssXml.substringBefore("<item")
        val title = extractXmlTag(channelHeader, "title")?.trim()?.ifBlank { null } ?: handle.username
        val bio = htmlToPlainText(extractXmlTag(channelHeader, "description").orEmpty())
        val avatarUrl = Regex("""<image>.*?<url>(.*?)</url>.*?</image>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(channelHeader)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.startsWith("http") }

        val posts = mutableListOf<FacebookPostData>()
        val itemRegex = Regex("""<item\b[^>]*>(.*?)</item>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        for (m in itemRegex.findAll(rssXml)) {
            val block = m.groupValues[1]
            val guid = extractXmlTag(block, "guid")?.trim()
            val link = extractXmlTag(block, "link")?.trim()
            val descHtml = extractXmlTag(block, "description").orEmpty()
            val text = htmlToPlainText(descHtml)
            val pubDate = extractXmlTag(block, "pubDate")?.trim()
            val createdAt = parseRfc1123Seconds(pubDate) ?: (System.currentTimeMillis() / 1000L)

            val images = LinkedHashSet<String>()
            val mediaRegex = Regex("""<(?:media:content|enclosure)\b[^>]*url=["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
            for (mm in mediaRegex.findAll(block)) {
                val tag = mm.value.lowercase()
                val url = FacebookHtmlParser.unescapeHtml(mm.groupValues[1])
                if (url.startsWith("http") && (!tag.contains("type=") || tag.contains("image/"))) {
                    images += url
                }
            }

            val idKey = guid ?: link ?: "$createdAt:${text.take(60)}"
            val fp = computeFingerprint("masto-rss", "${handle.instanceHost}/${handle.username}", idKey)
            val post = FacebookPostData(
                fingerprint = fp,
                postId = guid?.substringAfterLast('/'),
                createdAtSec = createdAt,
                text = text,
                permalinkUrl = link ?: handle.canonicalUrl,
                imageUrls = images.toList(),
            )
            if (post.hasPublishableContent) posts += post
        }

        return FacebookProfileData(
            canonicalUrl = handle.canonicalUrl,
            name = FacebookHtmlParser.unescapeHtml(title),
            bio = bio,
            avatarUrl = avatarUrl,
            posts = posts.distinctBy { it.fingerprint }.sortedByDescending { it.createdAtSec },
        )
    }

    /**
     * Converts Fediverse/Mastodon HTML status & bio content into clean readable
     * plain text while preserving full link URLs.
     */
    internal fun htmlToPlainText(html: String): String {
        if (html.isBlank()) return ""
        var s = html
        // Preserve full href URL when link text is truncated or hidden via Mastodon's ellipsis spans.
        s = Regex("""<a\b[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .replace(s) { match ->
                val href = FacebookHtmlParser.unescapeHtml(match.groupValues[1]).trim()
                val inner = match.groupValues[2].replace(Regex("""<[^>]+>"""), "").trim()
                val decodedInner = FacebookHtmlParser.unescapeHtml(inner)
                when {
                    decodedInner.startsWith("#") || decodedInner.startsWith("@") -> decodedInner
                    href.startsWith("http") && (decodedInner.isEmpty() || decodedInner.contains("…") || decodedInner.contains("...")) -> href
                    href.startsWith("http") && !decodedInner.contains("://") && !decodedInner.equals(href, ignoreCase = true) && decodedInner.contains('.') -> href
                    else -> decodedInner.ifBlank { href }
                }
            }
        s = s.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("""</p>\s*<p[^>]*>""", RegexOption.IGNORE_CASE), "\n\n")
        s = s.replace(Regex("""</?p[^>]*>""", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("""<[^>]+>"""), "")
        s = FacebookHtmlParser.unescapeHtml(s)
        s = s.replace(Regex("""\n{3,}"""), "\n\n")
        return s.trim()
    }

    private data class ParsedSelfReply(
        val statusId: String,
        val createdAtSec: Long,
        val text: String,
        val urls: List<String>,
        val imageUrls: List<String>,
        val videos: List<BridgeVideoAttachment> = emptyList(),
    )

    private fun extractXmlTag(xml: String, tag: String): String? {
        val regex = Regex("""<$tag\b[^>]*>(.*?)</$tag>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val raw = regex.find(xml)?.groupValues?.getOrNull(1)?.trim() ?: return null
        return raw.removePrefix("<![CDATA[").removeSuffix("]]>").trim()
    }

    private fun extractInlineUrls(text: String): List<String> =
        Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
            .findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '!') }
            .toList()

    private fun parseIsoSeconds(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso.trim()).epochSecond }.getOrNull()
    }

    private fun parseRfc1123Seconds(date: String?): Long? {
        if (date.isNullOrBlank()) return null
        return runCatching { ZonedDateTime.parse(date.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }
            .getOrNull()
    }

    private fun computeFingerprint(prefix: String, scope: String, id: String): String {
        val raw = "$prefix|${scope.lowercase()}|$id"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.numInt(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()

    private fun JsonObject.numDouble(key: String): Double? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
}
