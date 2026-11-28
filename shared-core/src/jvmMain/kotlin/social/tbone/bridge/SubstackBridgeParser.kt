package social.tbone.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Parses a Substack publication into [FacebookPostData] posts that are destined
 * for **NIP-23 long-form articles** (`kind 30023`), not `kind 1` notes.
 *
 * Why long-form: a Substack post is an essay with a title, a standfirst, section
 * headings and often 20+ paragraphs. Publishing that as a `kind 1` note — which is
 * how every other bridge in this app works — flattens the structure, blows past
 * most clients' note-length limits, and loses the title entirely, so the note
 * reads like a truncated wall of text. Substack posts therefore carry
 * [FacebookPostData.longFormTitle] / [FacebookPostData.longFormBody] and are built
 * by [FacebookBridgeNoteBuilder.buildLongFormNote].
 *
 * Two sources are supported, because Substack exposes both and they fail
 * independently:
 *  - RSS (`https://<publication>.substack.com/feed`) — full `content:encoded`.
 *  - The archive JSON API (`/api/v1/archive?sort=new&limit=20`) — used when the
 *    feed is disabled (some publications turn it off) or blocked by a paywall
 *    interstitial. Bodies there can be truncated previews, which is the honest
 *    thing to publish for a paid post.
 *
 * Pure Kotlin (no android.*), so every case is JVM unit-tested against captured
 * fixture payloads.
 */
object SubstackBridgeParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Extracts the publication name from a canonical `https://<pub>.substack.com` URL. */
    fun publicationName(baseUrl: String): String =
        baseUrl.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore(".substack.com")
            .ifBlank { "Substack" }

    // ── RSS ──────────────────────────────────────────────────────────────────

    /**
     * Parses a Substack RSS feed. Returns `null` when [rssXml] is not a feed or
     * contains no readable items, so the fetcher can fall back to the archive API.
     */
    fun parseFeed(rssXml: String, baseUrl: String): FacebookProfileData? {
        if (!rssXml.contains("<item", ignoreCase = true) &&
            !rssXml.contains("<channel", ignoreCase = true)
        ) {
            return null
        }
        val channelHeader = rssXml.substringBefore("<item", missingDelimiterValue = rssXml)
        val feedTitle = xmlTag(channelHeader, "title")?.let(::text)
        val feedDescription = xmlHtml(channelHeader, "description")?.let(::text)
        val avatarUrl = Regex("""<image>.*?<url>(.*?)</url>.*?</image>""", DOT_ALL)
            .find(channelHeader)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.startsWith("http") }
            ?: Regex("""<itunes:image\b[^>]*href=["']([^"']+)["']""", IGNORE_CASE)
                .find(channelHeader)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it.startsWith("http") }

        val posts = mutableListOf<FacebookPostData>()
        for (match in Regex("""<item\b[^>]*>(.*?)</item>""", DOT_ALL_IC).findAll(rssXml)) {
            val block = match.groupValues[1]
            val link = xmlTag(block, "link")?.trim()
            val guid = xmlTag(block, "guid")?.trim()
            val title = xmlTag(block, "title")?.let(::text)?.takeIf { it.isNotBlank() }
            val isoOrRfcDate = xmlTag(block, "pubDate")?.trim()
            // Substack ships the full body in content:encoded (CDATA, ready to use);
            // description is the excerpt and arrives as *escaped entities*
            // (`&lt;p&gt;…`), so it has to be decoded exactly once before conversion.
            val bodyHtml = xmlHtml(block, "content:encoded").orEmpty()
                .ifBlank { xmlHtml(block, "description").orEmpty() }
            val summaryHtml = xmlHtml(block, "description").orEmpty()

            val createdAt = parseDate(isoOrRfcDate) ?: (System.currentTimeMillis() / 1000L)
            val body = htmlToMarkdown(bodyHtml)
            val summary = htmlToMarkdown(summaryHtml).takeIf { it.isNotBlank() && it != body }

            val cover = Regex("""<(?:enclosure|media:content)\b[^>]*url=["']([^"']+)["']""", IGNORE_CASE)
                .find(block)?.groupValues?.getOrNull(1)?.let(FacebookHtmlParser::unescapeHtml)
                ?.takeIf { it.startsWith("http") && !it.contains(".mp3", ignoreCase = true) }
                ?: body.firstImageUrl()
            val images = buildList {
                cover?.let(::add)
                body.allImageUrls().forEach { if (it !in this) add(it) }
            }

            val slug = link?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: guid?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            val fingerprint = fingerprint(baseUrl, slug ?: "$createdAt:${body.take(60)}")
            val post = FacebookPostData(
                fingerprint = fingerprint,
                postId = slug,
                createdAtSec = createdAt,
                text = summary.orEmpty(),
                permalinkUrl = link?.takeIf { it.startsWith("http") },
                imageUrls = images,
                longFormTitle = title ?: summary?.lineSequence()?.firstOrNull()?.take(120),
                longFormBody = body.takeIf { it.isNotBlank() },
                longFormSummary = summary,
            )
            if (post.hasPublishableContent) posts += post
        }
        if (posts.isEmpty()) return null

        return FacebookProfileData(
            canonicalUrl = baseUrl,
            pageId = publicationName(baseUrl).takeIf { it.isNotBlank() },
            name = feedTitle ?: publicationName(baseUrl),
            bio = feedDescription.orEmpty(),
            avatarUrl = avatarUrl,
            posts = posts.distinctBy { it.fingerprint }.sortedByDescending { it.createdAtSec },
        )
    }

    // ── Archive JSON API ─────────────────────────────────────────────────────

    /**
     * Parses `GET <publication>/api/v1/archive?sort=new&limit=<n>`.
     *
     * Bodies from this endpoint can be truncated (paid posts return only a
     * preview), which is exactly what should be mirrored — never the paywalled
     * full text, even when the feed hands it over.
     */
    fun parseArchive(jsonText: String, baseUrl: String): FacebookProfileData? {
        val root = runCatching { json.parseToJsonElement(jsonText) }.getOrNull() ?: return null
        val items: List<JsonObject> = when (root) {
            is JsonArray -> root.filterIsInstance<JsonObject>()
            is JsonObject -> (root["posts"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
            else -> emptyList()
        }
        if (items.isEmpty()) return null

        val posts = items.mapNotNull { item ->
            val title = item.str("title")?.trim()?.takeIf { it.isNotBlank() }
            val subtitle = item.str("subtitle")?.trim()?.takeIf { it.isNotBlank() }
            val description = item.str("description")?.trim().orEmpty()
            val bodyHtml = description.ifBlank { item.str("truncated_body_text").orEmpty() }
                .ifBlank { item.str("body_html").orEmpty() }
            val body = htmlToMarkdown(bodyHtml)
            val createdAt = parseDate(item.str("post_date")) ?: (System.currentTimeMillis() / 1000L)
            val link = item.str("canonical_url")?.takeIf { it.startsWith("http") }
            val slug = item.str("slug")?.takeIf { it.isNotBlank() }
                ?: link?.substringAfterLast('/')
            val cover = item.str("cover_image")?.takeIf { it.startsWith("http") }
            if (title == null && body.isBlank()) return@mapNotNull null

            FacebookPostData(
                fingerprint = fingerprint(baseUrl, slug ?: "$createdAt:${title.orEmpty().take(60)}"),
                postId = slug,
                createdAtSec = createdAt,
                text = subtitle.orEmpty(),
                permalinkUrl = link,
                imageUrls = listOfNotNull(cover) + body.allImageUrls().filter { it != cover },
                longFormTitle = title,
                longFormBody = body.takeIf { it.isNotBlank() },
                longFormSummary = subtitle,
            )
        }
        if (posts.isEmpty()) return null

        return FacebookProfileData(
            canonicalUrl = baseUrl,
            pageId = publicationName(baseUrl),
            name = publicationName(baseUrl),
            posts = posts.distinctBy { it.fingerprint }.sortedByDescending { it.createdAtSec },
        )
    }

    // ── HTML → Markdown ──────────────────────────────────────────────────────

    /**
     * Converts Substack's post HTML into the Markdown that `kind 30023` content is
     * expected to carry.
     *
     * Deliberately small: paragraphs, headings, emphasis, lists, quotes, code and
     * links are preserved because clients render them; everything else (scripts,
     * styles, Substack's own subscribe/paywall widgets, tracking pixels) is
     * dropped so a mirrored article reads like the article rather than like a web
     * page.
     */
    fun htmlToMarkdown(html: String): String {
        if (html.isBlank()) return ""
        var s = html

        // Never mirror the paywall / subscribe machinery.
        s = s.replace(
            Regex(
                """<(script|style|noscript)\b[^>]*>.*?</\1>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            ),
            "",
        )
        s = s.replace(
            Regex("""<div\b[^>]*class=["'][^"']*(subscription-widget|paywall|subscribe-widget|pencraft pc-reset[^"']*caption)[^"']*["'][^>]*>.*?</div>""", DOT_ALL_IC),
            "",
        )

        // Headings.
        for (level in 1..6) {
            val hashes = "#".repeat(level)
            s = s.replace(Regex("""<h$level\b[^>]*>(.*?)</h$level>""", DOT_ALL_IC)) { m ->
                "\n\n$hashes ${text(m.groupValues[1])}\n\n"
            }
        }

        // Emphasis and inline code.
        s = s.replace(Regex("""<(strong|b)\b[^>]*>(.*?)</\1>""", DOT_ALL_IC)) { m -> "**${text(m.groupValues[2])}**" }
        s = s.replace(Regex("""<(em|i)\b[^>]*>(.*?)</\1>""", DOT_ALL_IC)) { m -> "_${text(m.groupValues[2])}_" }
        s = s.replace(Regex("""<code\b[^>]*>(.*?)</code>""", DOT_ALL_IC)) { m -> "`${text(m.groupValues[1])}`" }
        s = s.replace(Regex("""<pre\b[^>]*>(.*?)</pre>""", DOT_ALL_IC)) { m -> "\n\n```\n${text(m.groupValues[1])}\n```\n\n" }
        s = s.replace(Regex("""<blockquote\b[^>]*>(.*?)</blockquote>""", DOT_ALL_IC)) { m ->
            val quoted = text(m.groupValues[1]).trim().lineSequence().joinToString("\n") { "> $it" }
            "\n\n$quoted\n\n"
        }

        // Links and images.
        s = s.replace(Regex("""<a\b[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""", DOT_ALL_IC)) { m ->
            val href = FacebookHtmlParser.unescapeHtml(m.groupValues[1]).trim()
            val label = text(m.groupValues[2]).trim()
            when {
                !href.startsWith("http") -> href
                label.isEmpty() || label == href -> href
                else -> "[$label]($href)"
            }
        }
        s = s.replace(Regex("""<img\b[^>]*src=["']([^"']+)["'][^>]*>""", IGNORE_CASE)) { m ->
            val src = FacebookHtmlParser.unescapeHtml(m.groupValues[1]).trim()
            if (src.startsWith("http")) "\n\n![]($src)\n\n" else ""
        }

        // Lists.
        s = s.replace(Regex("""<li\b[^>]*>(.*?)</li>""", DOT_ALL_IC)) { m -> "- ${text(m.groupValues[1]).trim()}\n" }
        s = s.replace(Regex("""</?(ul|ol)\b[^>]*>""", IGNORE_CASE), "\n")

        // Paragraphs and line breaks.
        s = s.replace(Regex("""<br\s*/?>""", IGNORE_CASE), "\n")
        s = s.replace(Regex("""</p>\s*<p\b[^>]*>""", IGNORE_CASE), "\n\n")
        s = s.replace(Regex("""</?p\b[^>]*>""", IGNORE_CASE), "\n\n")

        // Remaining tags.
        s = s.replace(Regex("""<[^>]+>"""), "")
        s = FacebookHtmlParser.unescapeHtml(s)
        s = s.replace("\r\n", "\n").replace('\u00a0', ' ')
        s = s.replace(Regex("""[ \t]+\n"""), "\n")
        s = s.replace(Regex("""\n{3,}"""), "\n\n")
        return s.trim()
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun text(fragment: String): String =
        FacebookHtmlParser.unescapeHtml(fragment.replace(Regex("""<[^>]+>"""), "")).trim()

    private fun String.firstImageUrl(): String? = allImageUrls().firstOrNull()

    private fun String.allImageUrls(): List<String> =
        Regex("""!\[\]\((\S+?)\)""").findAll(this).map { it.groupValues[1] }.toList()

    /**
     * Extracts an HTML-bearing tag. CDATA payloads are already literal HTML;
     * everything else is entity-escaped by the feed generator and gets decoded once.
     */
    private fun xmlHtml(xml: String, tag: String): String? {
        val regex = Regex("""<$tag\b[^>]*>(.*?)</$tag>""", DOT_ALL_IC)
        val raw = regex.find(xml)?.groupValues?.getOrNull(1)?.trim() ?: return null
        return if (raw.startsWith("<![CDATA[")) {
            raw.removePrefix("<![CDATA[").removeSuffix("]]>").trim()
        } else {
            FacebookHtmlParser.unescapeHtml(raw).trim()
        }
    }

    private fun xmlTag(xml: String, tag: String): String? {
        val raw = Regex("""<$tag\b[^>]*>(.*?)</$tag>""", DOT_ALL_IC)
            .find(xml)?.groupValues?.getOrNull(1)?.trim() ?: return null
        return raw.removePrefix("<![CDATA[").removeSuffix("]]>").trim()
    }

    private fun parseDate(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        runCatching { Instant.parse(trimmed).epochSecond }.getOrNull()?.let { return it }
        return runCatching {
            ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
        }.getOrNull()
    }

    private fun fingerprint(baseUrl: String, id: String): String {
        val raw = "substack|${baseUrl.lowercase()}|$id"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private val IGNORE_CASE = setOf(RegexOption.IGNORE_CASE)
    private val DOT_ALL = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    private val DOT_ALL_IC = DOT_ALL
}
