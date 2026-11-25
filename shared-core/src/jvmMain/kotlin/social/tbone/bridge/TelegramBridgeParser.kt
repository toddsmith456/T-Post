package social.tbone.bridge

import java.security.MessageDigest
import java.time.Instant

/**
 * Parses Telegram's static server-rendered public channel web preview at
 * `https://t.me/s/<channel>` — zero JavaScript, zero login, zero API keys.
 *
 * Extracts:
 *  - Channel title, description (bio), and avatar
 *  - Sequential `data-post="<channel>/<msgId>"` messages (exact dedup IDs)
 *  - Clean message text preserving inline URLs & line breaks
 *  - Single photos and multi-photo albums (`tgme_widget_message_photo_wrap`)
 *  - Link previews (`tgme_widget_message_link_preview`)
 *  - Forwarded-from attribution (`tgme_widget_message_forwarded_from_name`)
 *
 * Pure Kotlin (no android.* dependencies) for full JVM unit testing.
 */
object TelegramBridgeParser {

    private val TITLE_REGEX = Regex(
        """<div[^>]*class=["'][^"']*tgme_channel_info_header_title[^"']*["'][^>]*>(.*?)</div>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val DESC_REGEX = Regex(
        """<div[^>]*class=["'][^"']*tgme_channel_info_description[^"']*["'][^>]*>(.*?)</div>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val CHANNEL_AVATAR_REGEX = Regex(
        """<i[^>]*class=["'][^"']*tgme_page_photo_image[^"']*["'][^>]*>.*?<img[^>]*src=["']([^"']+)["']""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val OG_TITLE_REGEX = Regex(
        """<meta[^>]*property=["']og:title["'][^>]*content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val OG_IMAGE_REGEX = Regex(
        """<meta[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val DATA_POST_REGEX = Regex("""data-post=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    private val DATETIME_REGEX = Regex("""<time[^>]*datetime=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    private val PHOTO_BG_REGEX = Regex(
        """tgme_widget_message_photo_wrap[^>]*style=["'][^"']*background-image:\s*url\(\s*['"]?([^'")\s]+)['"]?\s*\)""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    /** `<video src="...">` inside a `tgme_widget_message_video_player` block. */
    private val VIDEO_SRC_REGEX = Regex(
        """<video[^>]*src=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    /** Poster frame of a Telegram video (`tgme_widget_message_video_thumb`). */
    private val VIDEO_THUMB_REGEX = Regex(
        """tgme_widget_message_video_thumb[^>]*style=["'][^"']*background-image:\s*url\(\s*['"]?([^'")\s]+)['"]?\s*\)""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    /** `mm:ss` / `h:mm:ss` duration badge on a Telegram video. */
    private val VIDEO_DURATION_REGEX = Regex(
        """class=["'][^"']*message_video_duration[^"']*["'][^>]*>\s*([0-9:]{3,8})\s*<""",
        RegexOption.IGNORE_CASE,
    )

    private val LINK_PREVIEW_HREF_REGEX = Regex(
        """<a[^>]*class=["'][^"']*tgme_widget_message_link_preview[^"']*["'][^>]*href=["']([^"']+)["']""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val LINK_PREVIEW_TITLE_REGEX = Regex(
        """<div[^>]*class=["'][^"']*link_preview_title[^"']*["'][^>]*>(.*?)</div>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val FORWARDED_FROM_REGEX = Regex(
        """class=["'][^"']*tgme_widget_message_forwarded_from_name[^"']*["'][^>]*>(.*?)</(?:a|span)>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    fun parseChannelHtml(html: String, channelUsername: String): FacebookProfileData? {
        if (!html.contains("tgme_channel_info", ignoreCase = true) &&
            !html.contains("tgme_widget_message", ignoreCase = true)
        ) {
            return null
        }

        val canonicalUrl = "https://t.me/s/$channelUsername"
        val rawTitle = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::stripTagsClean)
            ?: OG_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(FacebookHtmlParser::unescapeHtml)?.trim()
                ?.removePrefix("Telegram: Contact @")?.trim()
        val name = rawTitle?.takeIf { it.isNotBlank() } ?: channelUsername

        val bio = DESC_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::htmlToPlainText).orEmpty()
        val avatarUrl = (CHANNEL_AVATAR_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: OG_IMAGE_REGEX.find(html)?.groupValues?.getOrNull(1))
            ?.let(FacebookHtmlParser::unescapeHtml)
            ?.takeIf { it.startsWith("http") && !it.contains("telegram.org/img/t_logo") }

        val posts = mutableListOf<FacebookPostData>()
        val wrapMarker = "<div class=\"tgme_widget_message_wrap"
        val chunks = html.split(wrapMarker).drop(1)

        for (chunk in chunks) {
            // Skip pure service notices ("Channel photo updated", "pinned a message" stubs).
            if (chunk.contains("tgme_widget_message_service_msg", ignoreCase = true) &&
                !chunk.contains("tgme_widget_message_text", ignoreCase = true) &&
                !chunk.contains("tgme_widget_message_photo_wrap", ignoreCase = true)
            ) {
                continue
            }

            val dataPost = DATA_POST_REGEX.find(chunk)?.groupValues?.getOrNull(1)?.trim() ?: continue
            val msgId = dataPost.substringAfterLast('/').takeIf { it.isNotBlank() } ?: continue
            val datetimeIso = DATETIME_REGEX.find(chunk)?.groupValues?.getOrNull(1)?.trim()
            val createdAtSec = parseIsoSeconds(datetimeIso) ?: continue

            val textHtml = extractMessageTextHtml(chunk)
            val text = htmlToPlainText(textHtml.orEmpty())

            val images = LinkedHashSet<String>()
            for (pm in PHOTO_BG_REGEX.findAll(chunk)) {
                val url = FacebookHtmlParser.unescapeHtml(pm.groupValues[1]).trim()
                if (url.startsWith("http")) images += url
            }

            // Telegram video posts used to bridge as their poster frame only.
            val videos = mutableListOf<BridgeVideoAttachment>()
            val videoSrc = VIDEO_SRC_REGEX.find(chunk)?.groupValues?.getOrNull(1)
                ?.let(FacebookHtmlParser::unescapeHtml)?.trim()?.takeIf { it.startsWith("http") }
            if (videoSrc != null) {
                val thumb = VIDEO_THUMB_REGEX.find(chunk)?.groupValues?.getOrNull(1)
                    ?.let(FacebookHtmlParser::unescapeHtml)?.trim()?.takeIf { it.startsWith("http") }
                val duration = VIDEO_DURATION_REGEX.find(chunk)?.groupValues?.getOrNull(1)
                    ?.let(::parseClockSeconds)
                videos += BridgeVideoAttachment(
                    directUrl = videoSrc,
                    thumbnailUrl = thumb,
                    durationSeconds = duration,
                )
                // The poster is no longer a stand-alone photo attachment.
                if (thumb != null) images.remove(thumb)
            }

            val linkUrl = LINK_PREVIEW_HREF_REGEX.find(chunk)?.groupValues?.getOrNull(1)
                ?.let(FacebookHtmlParser::unescapeHtml)?.trim()?.takeIf { it.startsWith("http") }
            val linkTitle = LINK_PREVIEW_TITLE_REGEX.find(chunk)?.groupValues?.getOrNull(1)
                ?.let(::stripTagsClean)?.takeIf { it.isNotBlank() }

            val forwardedFrom = FORWARDED_FROM_REGEX.find(chunk)?.groupValues?.getOrNull(1)
                ?.let(::stripTagsClean)?.takeIf { it.isNotBlank() }

            val fp = computeFingerprint("tg", channelUsername, msgId)
            val permalink = "https://t.me/$dataPost"
            val post = FacebookPostData(
                fingerprint = fp,
                postId = msgId,
                createdAtSec = createdAtSec,
                text = if (forwardedFrom != null && text.isNotBlank()) "Forwarded from $forwardedFrom:\n$text" else text,
                linkTitle = linkTitle,
                linkUrl = linkUrl,
                permalinkUrl = permalink,
                imageUrls = images.toList(),
                videos = videos.toList(),
            )
            if (post.hasPublishableContent) {
                posts += post
            }
        }

        return FacebookProfileData(
            canonicalUrl = canonicalUrl,
            pageId = channelUsername.lowercase(),
            name = name,
            bio = bio,
            avatarUrl = avatarUrl,
            posts = posts.distinctBy { it.fingerprint }.sortedByDescending { it.createdAtSec },
        )
    }

    // ── Internals ────────────────────────────────────────────────────────────

    /**
     * Extracts the main message text `<div class="tgme_widget_message_text ...">...</div>`
     * while respecting nested `<div>` tags inside the message block.
     */
    private fun extractMessageTextHtml(chunk: String): String? {
        val openMatch = Regex(
            """<div\b[^>]*class=["'][^"']*tgme_widget_message_text[^"']*["'][^>]*>""",
            RegexOption.IGNORE_CASE,
        ).find(chunk) ?: return null

        val contentStart = openMatch.range.last + 1
        var depth = 1
        var pos = contentStart
        val tagRegex = Regex("""<(/?)div\b[^>]*>""", RegexOption.IGNORE_CASE)
        for (m in tagRegex.findAll(chunk, contentStart)) {
            if (m.groupValues[1] == "/") {
                depth--
                if (depth == 0) {
                    return chunk.substring(contentStart, m.range.first)
                }
            } else {
                depth++
            }
            pos = m.range.last + 1
        }
        return chunk.substring(contentStart, pos.coerceAtMost(chunk.length))
    }

    private fun htmlToPlainText(html: String): String {
        if (html.isBlank()) return ""
        var s = html
        // Preserve outbound link URLs when anchor text is descriptive (e.g. "Read more").
        s = Regex("""<a\b[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .replace(s) { match ->
                val href = FacebookHtmlParser.unescapeHtml(match.groupValues[1]).trim()
                val inner = stripTagsClean(match.groupValues[2])
                when {
                    inner.startsWith("#") || inner.startsWith("@") -> inner
                    href.startsWith("http") && inner.isBlank() -> href
                    href.startsWith("http") && !inner.contains("://") && !href.contains(inner, ignoreCase = true) ->
                        "$inner ($href)"
                    else -> inner.ifBlank { href }
                }
            }
        s = s.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("""<[^>]+>"""), "")
        s = FacebookHtmlParser.unescapeHtml(s)
        s = s.replace(Regex("""\n{3,}"""), "\n\n")
        return s.trim()
    }

    private fun stripTagsClean(html: String): String =
        FacebookHtmlParser.unescapeHtml(html.replace(Regex("""<[^>]+>"""), "")).trim()

    /** `"1:23"` / `"1:02:03"` → seconds. */
    private fun parseClockSeconds(raw: String?): Long? {
        val parts = raw?.trim()?.split(':')?.mapNotNull { it.toLongOrNull() } ?: return null
        if (parts.isEmpty()) return null
        return parts.fold(0L) { acc, part -> acc * 60L + part }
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
}
