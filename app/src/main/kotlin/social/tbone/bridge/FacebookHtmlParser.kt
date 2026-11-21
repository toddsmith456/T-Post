package social.tbone.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.security.MessageDigest

/**
 * Extracts public Facebook profile metadata and timeline posts from:
 *
 *  1. **PagePluginV2 embed HTML** (`https://www.facebook.com/plugins/page.php?...&tabs=timeline`):
 *     Compact (~85 KB), unauthenticated, exposes a clean flat JSON props object
 *     (`pageID`, `pageName`, `pageDescription`, `profilePicURL`, `coverPhotoURL`,
 *     and `timelinePosts` with up to 5 latest posts including full albums and
 *     shared `attachedStory` payloads).
 *  2. **Desktop SSR HTML** (`https://www.facebook.com/<handle>`):
 *     Fallback & enrichment source using OpenGraph `<meta>` tags plus Facebook's
 *     embedded `<script type="application/json">` Relay payloads
 *     (`profile_header_renderer`, `delegate_page.best_description`,
 *     `profile_status_text`, and `timeline_list_feed_units`).
 *
 * Pure Kotlin (no android.* dependencies) so every code path is JVM unit-tested.
 */
object FacebookHtmlParser {

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private const val PAGE_PLUGIN_MARKER = "\"PagePluginV2.react\""

    private val SCRIPT_JSON_REGEX = Regex(
        """<script\b[^>]*type\s*=\s*["']application/json["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val META_TAG_REGEX = Regex(
        """<meta\b[^>]*>""",
        RegexOption.IGNORE_CASE,
    )

    private val TITLE_REGEX = Regex(
        """<title[^>]*>(.*?)</title>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val ATTR_REGEX = Regex(
        """([a-zA-Z0-9_:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""",
    )

    /**
     * Parses `https://www.facebook.com/plugins/page.php` HTML.
     * Returns `null` when `PagePluginV2.react` props are not present (e.g. a
     * non-embeddable personal profile or an error page).
     */
    fun parsePagePluginHtml(html: String, canonicalUrl: String): FacebookProfileData? {
        val propsJson = extractJsonObjectAfterMarker(html, PAGE_PLUGIN_MARKER, "\"props\":")
            ?: return null
        val root = runCatching { lenientJson.parseToJsonElement(propsJson).jsonObject }
            .getOrNull() ?: return null

        val pageName = root.str("pageName")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val pageId = root.str("pageID")?.trim()?.takeIf { it.isNotEmpty() }
        val bio = root.str("pageDescription")?.trim().orEmpty()
        val avatarUrl = root.str("profilePicURL")?.takeIf { it.startsWith("http") }
        val bannerUrl = root.str("coverPhotoURL")?.takeIf { it.startsWith("http") }

        val posts = mutableListOf<FacebookPostData>()
        val timelinePosts = root["timelinePosts"] as? JsonArray ?: JsonArray(emptyList())
        for (elem in timelinePosts) {
            val obj = elem as? JsonObject ?: continue
            val createdTime = obj.long("createdTime") ?: continue
            val message = obj.str("message")?.trim().orEmpty()
            val linkTitle = obj.str("linkTitle")?.trim()?.takeIf { it.isNotEmpty() }
            val linkDomain = obj.str("linkDomain")?.trim()?.takeIf { it.isNotEmpty() }

            val attached = obj["attachedStory"] as? JsonObject
            val sharedAuthor = attached?.str("actorName")?.trim()?.takeIf { it.isNotEmpty() }
            val sharedText = attached?.str("message")?.trim()?.takeIf { it.isNotEmpty() }

            val images = LinkedHashSet<String>()
            val album = obj["albumPhotoURLs"] as? JsonArray
            if (album != null && album.isNotEmpty()) {
                for (u in album) {
                    val url = (u as? JsonPrimitive)?.contentOrNull?.trim()
                    if (!url.isNullOrEmpty() && url.startsWith("http")) images += url
                }
            } else {
                obj.str("photoURL")?.trim()?.takeIf { it.startsWith("http") }?.let { images += it }
            }
            if (images.isEmpty()) {
                attached?.str("photoURL")?.trim()?.takeIf { it.startsWith("http") }?.let { images += it }
            }

            val fingerprint = computePostFingerprint(
                scope = pageId ?: canonicalUrl,
                postId = null,
                createdAtSec = createdTime,
                text = message.ifBlank { sharedText.orEmpty() },
                imageCount = images.size,
            )

            val post = FacebookPostData(
                fingerprint = fingerprint,
                postId = null,
                createdAtSec = createdTime,
                text = message,
                sharedAuthor = sharedAuthor,
                sharedText = sharedText,
                linkTitle = linkTitle,
                linkDomain = linkDomain,
                permalinkUrl = canonicalUrl,
                imageUrls = images.toList(),
            )
            if (post.hasPublishableContent) posts += post
        }

        return FacebookProfileData(
            canonicalUrl = canonicalUrl,
            pageId = pageId,
            name = pageName,
            bio = bio,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            posts = posts.distinctBy { it.fingerprint }.sortedByDescending { it.createdAtSec },
        )
    }

    /**
     * Parses a desktop `https://www.facebook.com/<handle>` SSR HTML response.
     * Used as fallback for profiles that don't expose `PagePluginV2.react` and
     * as an enrichment source for higher-resolution avatars or missing bios.
     */
    fun parseDesktopProfileHtml(html: String, canonicalUrl: String): FacebookProfileData? {
        val meta = extractMetaTags(html)
        val rawTitle = meta["og:title"]
            ?: TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::unescapeHtml)?.trim()

        // Detect login wall / generic landing page.
        if (rawTitle != null && isLoginWallTitle(rawTitle)) {
            return null
        }

        var pageId: String? = null
        var name: String? = rawTitle?.let(::cleanFacebookTitle)
        var bio: String? = null
        var avatarUrl: String? = meta["og:image"]?.takeIf { it.startsWith("http") }
        var bannerUrl: String? = null

        val postsByFingerprint = LinkedHashMap<String, FacebookPostData>()

        for (match in SCRIPT_JSON_REGEX.findAll(html)) {
            val rawJson = match.groupValues[1].trim()
            if (rawJson.isEmpty()) continue
            val root = runCatching { lenientJson.parseToJsonElement(rawJson) }.getOrNull() ?: continue

            walkJsonObjects(root) { obj ->
                // 1. Profile header renderer (authoritative name, ID, avatar, cover)
                val header = obj["profile_header_renderer"] as? JsonObject
                val headerUser = header?.get("user") as? JsonObject
                if (headerUser != null) {
                    headerUser.str("name")?.trim()?.takeIf { it.isNotEmpty() }?.let { name = it }
                    headerUser.str("id")?.trim()?.takeIf { it.isNotEmpty() }?.let { pageId = it }
                    if (avatarUrl == null) {
                        val picLarge = (headerUser["profilePicLarge"] as? JsonObject)?.str("uri")
                        val picMed = (headerUser["profilePicMedium"] as? JsonObject)?.str("uri")
                        avatarUrl = (picLarge ?: picMed)?.takeIf { it.startsWith("http") }
                    }
                    if (bannerUrl == null) {
                        val coverPhoto = headerUser["cover_photo"] as? JsonObject
                        val photo = coverPhoto?.get("photo") as? JsonObject
                        val coverImg = (photo?.get("image") as? JsonObject)?.str("uri")
                        bannerUrl = coverImg?.takeIf { it.startsWith("http") }
                    }
                }

                // 2. Bio / intro description
                if (bio.isNullOrBlank()) {
                    val delegatePage = obj["delegate_page"] as? JsonObject
                    val delegateDesc = (delegatePage?.get("best_description") as? JsonObject)?.str("text")
                    val bestDesc = (obj["best_description"] as? JsonObject)?.str("text")
                    val statusText = (obj["profile_status_text"] as? JsonObject)?.str("text")
                    val candidate = (delegateDesc ?: bestDesc ?: statusText)?.trim()
                    if (!candidate.isNullOrEmpty()) bio = candidate
                }

                // 3. Timeline feed units (SSR Story nodes)
                val feedUnits = obj["timeline_list_feed_units"] as? JsonObject
                val edges = feedUnits?.get("edges") as? JsonArray
                if (edges != null) {
                    for (edgeElem in edges) {
                        val node = (edgeElem as? JsonObject)?.get("node") as? JsonObject ?: continue
                        val parsed = extractStoryNode(node, pageId ?: canonicalUrl, canonicalUrl)
                        if (parsed != null && parsed.hasPublishableContent) {
                            postsByFingerprint.putIfAbsent(parsed.fingerprint, parsed)
                        }
                    }
                }
            }
        }

        // Fall back to og:description for bio if embedded JSON had none.
        if (bio.isNullOrBlank()) {
            val ogDesc = meta["og:description"]?.trim().orEmpty()
            bio = extractBioFromOgDescription(ogDesc, name)
        }

        val resolvedName = name?.trim()?.takeIf { it.isNotEmpty() && !isLoginWallTitle(it) }
            ?: return null

        return FacebookProfileData(
            canonicalUrl = canonicalUrl,
            pageId = pageId,
            name = resolvedName,
            bio = bio.orEmpty().trim(),
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            posts = postsByFingerprint.values.sortedByDescending { it.createdAtSec },
        )
    }

    /**
     * Merges a primary [FacebookProfileData] (typically from PagePluginV2) with
     * an enrichment/fallback snapshot (typically from desktop SSR HTML), keeping
     * the richest profile fields and deduplicated union of posts.
     */
    fun merge(primary: FacebookProfileData, secondary: FacebookProfileData?): FacebookProfileData {
        if (secondary == null) return primary

        val mergedPosts = LinkedHashMap<String, FacebookPostData>()
        // Index primary posts first (usually 5 from PagePluginV2).
        for (p in primary.posts) {
            mergedPosts[p.fingerprint] = p
        }
        // Only add secondary posts that don't duplicate an existing post by timestamp+text.
        for (sp in secondary.posts) {
            val alreadyPresent = mergedPosts.values.any { existing ->
                existing.fingerprint == sp.fingerprint ||
                    (existing.createdAtSec == sp.createdAtSec &&
                        normalizeForKey(existing.text).take(60) == normalizeForKey(sp.text).take(60))
            }
            if (!alreadyPresent) {
                mergedPosts[sp.fingerprint] = sp
            }
        }

        // Prefer higher-resolution og:image avatar from desktop HTML when available.
        val bestAvatar = when {
            !secondary.avatarUrl.isNullOrBlank() && isHigherResAvatar(secondary.avatarUrl, primary.avatarUrl) ->
                secondary.avatarUrl
            !primary.avatarUrl.isNullOrBlank() -> primary.avatarUrl
            else -> secondary.avatarUrl
        }

        return FacebookProfileData(
            canonicalUrl = primary.canonicalUrl,
            pageId = primary.pageId ?: secondary.pageId,
            name = primary.name.ifBlank { secondary.name },
            bio = primary.bio.ifBlank { secondary.bio },
            avatarUrl = bestAvatar,
            bannerUrl = primary.bannerUrl ?: secondary.bannerUrl,
            posts = mergedPosts.values.sortedByDescending { it.createdAtSec },
        )
    }

    /**
     * Computes a deterministic post fingerprint stable across repeated fetches.
     *
     * Note: CDN image URLs carry expiring `oh=`/`oe=` query tokens, so they are
     * intentionally excluded from the fingerprint.
     */
    fun computePostFingerprint(
        scope: String,
        postId: String?,
        createdAtSec: Long,
        text: String,
        imageCount: Int,
    ): String {
        val normalizedScope = scope.trim().lowercase()
        val raw = if (!postId.isNullOrBlank() && postId.all { it.isDigit() }) {
            "$normalizedScope|id:$postId"
        } else {
            val textKey = normalizeForKey(text).take(120)
            "$normalizedScope|t:$createdAtSec|m:$imageCount|x:$textKey"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    // ── Internal helpers ─────────────────────────────────────────────────────

    private fun extractStoryNode(
        node: JsonObject,
        scope: String,
        canonicalUrl: String,
    ): FacebookPostData? {
        val postId = node.str("post_id")?.takeIf { it.isNotBlank() }
        var creationTime: Long? = node.long("creation_time")
        var message: String? = null
        var permalink: String? = node.str("wwwURL") ?: node.str("permalink_url")
        val images = LinkedHashSet<String>()

        walkJsonObjects(node) { d ->
            if (creationTime == null) {
                d.long("creation_time")?.let { creationTime = it }
            }
            if (permalink == null) {
                (d.str("wwwURL") ?: d.str("permalink_url"))
                    ?.takeIf { it.startsWith("http") }
                    ?.let { permalink = it }
            }
            if (message == null) {
                val msgObj = d["message"] as? JsonObject
                val msgText = msgObj?.str("text")?.trim()
                if (!msgText.isNullOrEmpty()) message = msgText
            }
            // Prefer high-res viewer_image / photo_image over small thumbnails.
            val attachments = d["attachments"] as? JsonArray
            if (attachments != null) {
                for (att in attachments) {
                    collectAttachmentImages(att, images)
                }
            }
        }

        val ctime = creationTime ?: return null
        val text = message.orEmpty()
        val fp = computePostFingerprint(
            scope = scope,
            postId = postId,
            createdAtSec = ctime,
            text = text,
            imageCount = images.size,
        )
        return FacebookPostData(
            fingerprint = fp,
            postId = postId,
            createdAtSec = ctime,
            text = text,
            permalinkUrl = permalink ?: canonicalUrl,
            imageUrls = images.toList(),
        )
    }

    private fun collectAttachmentImages(element: JsonElement, out: LinkedHashSet<String>) {
        // Walk media objects inside attachments; pick one best URI per media item
        // (viewer_image > photo_image > image > preferred_thumbnail.image) so we
        // don't emit both thumbnail and full-res copies of the same photo.
        walkJsonObjects(element) { obj ->
            val media = obj["media"] as? JsonObject ?: return@walkJsonObjects
            val best = (media["viewer_image"] as? JsonObject)?.str("uri")
                ?: (media["photo_image"] as? JsonObject)?.str("uri")
                ?: (media["image"] as? JsonObject)?.str("uri")
                ?: ((media["preferred_thumbnail"] as? JsonObject)?.get("image") as? JsonObject)?.str("uri")
                ?: (media["thumbnailImage"] as? JsonObject)?.str("uri")
            if (!best.isNullOrBlank() && best.startsWith("http")) {
                out += best
            }
        }
    }

    private fun extractJsonObjectAfterMarker(
        source: String,
        marker: String,
        keyPrefix: String,
    ): String? {
        val markerIdx = source.indexOf(marker)
        if (markerIdx < 0) return null
        val keyIdx = source.indexOf(keyPrefix, markerIdx)
        if (keyIdx < 0) return null
        val openBrace = source.indexOf('{', keyIdx + keyPrefix.length)
        if (openBrace < 0) return null

        var depth = 0
        var inString = false
        var escaped = false
        for (i in openBrace until source.length) {
            val c = source[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return source.substring(openBrace, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun extractMetaTags(html: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (match in META_TAG_REGEX.findAll(html)) {
            val tag = match.value
            val attrs = HashMap<String, String>()
            for (attr in ATTR_REGEX.findAll(tag)) {
                val key = attr.groupValues[1].lowercase()
                val value = attr.groupValues[2].ifEmpty { attr.groupValues[3] }
                attrs[key] = unescapeHtml(value)
            }
            val prop = attrs["property"] ?: attrs["name"] ?: continue
            val content = attrs["content"] ?: continue
            result.putIfAbsent(prop.lowercase(), content)
        }
        return result
    }

    private fun extractBioFromOgDescription(ogDesc: String, name: String?): String {
        if (ogDesc.isBlank()) return ""
        // Typical format: "Mark Zuckerberg. 121,433,940 followers · 642,564 talking about this. Bringing the world closer together."
        val talkingMarker = "talking about this."
        val idx = ogDesc.indexOf(talkingMarker, ignoreCase = true)
        if (idx >= 0) {
            return ogDesc.substring(idx + talkingMarker.length).trim()
        }
        val likesMarker = "likes."
        val lIdx = ogDesc.indexOf(likesMarker, ignoreCase = true)
        if (lIdx >= 0) {
            return ogDesc.substring(lIdx + likesMarker.length).trim()
        }
        val cleaned = if (!name.isNullOrBlank() && ogDesc.startsWith("$name.", ignoreCase = true)) {
            ogDesc.substring(name.length + 1).trim()
        } else {
            ogDesc
        }
        return cleaned
    }

    private fun cleanFacebookTitle(title: String): String = title
        .removeSuffix(" | Facebook")
        .removeSuffix(" - Facebook")
        .removeSuffix(" - Home | Facebook")
        .trim()

    private fun isLoginWallTitle(title: String): Boolean {
        val lower = title.lowercase()
        return lower == "facebook" ||
            lower.contains("log in or sign up") ||
            lower.contains("log into facebook") ||
            lower.contains("content not found") ||
            lower.contains("page not found")
    }

    private fun isHigherResAvatar(candidate: String, existing: String?): Boolean {
        if (existing.isNullOrBlank()) return true
        // og:image usually has s720x720 whereas plugin avatar can be smaller (e.g. s200x200 or p50x50)
        val candSize = extractCdnSizeHint(candidate)
        val existSize = extractCdnSizeHint(existing)
        return candSize > existSize
    }

    private fun extractCdnSizeHint(url: String): Int {
        val m = Regex("""[sp](\d{2,4})x(\d{2,4})""").find(url)
        return m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 400
    }

    private fun normalizeForKey(text: String): String = text
        .lowercase()
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun walkJsonObjects(element: JsonElement, visitor: (JsonObject) -> Unit) {
        when (element) {
            is JsonObject -> {
                visitor(element)
                for (value in element.values) {
                    walkJsonObjects(value, visitor)
                }
            }
            is JsonArray -> {
                for (item in element) {
                    walkJsonObjects(item, visitor)
                }
            }
            else -> Unit
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    internal fun unescapeHtml(input: String): String {
        if (!input.contains('&')) return input
        var out = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        out = Regex("""&#x([0-9A-Fa-f]+);""").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        out = Regex("""&#(\d+);""").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return out
    }
}
