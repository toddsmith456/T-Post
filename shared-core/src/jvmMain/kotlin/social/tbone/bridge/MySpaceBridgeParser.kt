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
 * Best-effort parser for public MySpace profiles.
 *
 * MySpace is a special case among the bridge platforms: it has no public API, no
 * RSS feeds and, since its 2020 relaunch, most profile content is served only to
 * signed-in sessions. The public profile page is still a server-rendered React
 * document, so the parser works in two passes:
 *
 *  1. **Hydration payload** — the page embeds its state as
 *     `window.__INITIAL_STATE__ = {…}` / `<script id="__NEXT_DATA__">` JSON. Any
 *     object inside it that looks like a post (a body string plus a timestamp) is
 *     turned into a [FacebookPostData]. This is where real posts appear when the
 *     profile is public.
 *
 *  2. **Open Graph fallback** — `og:title`, `og:description` and `og:image` are
 *     always present, so a profile that exposes no timeline still yields a usable
 *     mirrored identity (name, bio, avatar) with no posts.
 *
 * The fetcher raises a specific, actionable error when pass 1 finds nothing,
 * because "MySpace returned an empty page" and "this profile is friends-only" are
 * very different things for the user to act on.
 *
 * Pure Kotlin, so all of the above is JVM unit-tested against captured fixtures.
 */
object MySpaceBridgeParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Keys MySpace payloads use for the visible post body, in priority order. */
    private val BODY_KEYS = listOf("content", "body", "activityText", "caption", "text", "message")

    /** Keys that carry a creation timestamp, in priority order. */
    private val TIME_KEYS = listOf("postedOn", "createdAt", "created_at", "timestamp", "postDate", "datePublished")

    /**
     * Parses a MySpace profile page. Returns `null` only when the document carries
     * neither a hydration payload nor usable Open Graph metadata.
     */
    fun parseProfile(html: String, canonicalUrl: String): FacebookProfileData? {
        if (html.isBlank()) return null
        val handle = canonicalUrl.trimEnd('/').substringAfterLast('/')
        val og = openGraph(html)
        val embedded = hydrationJson(html)

        val posts = embedded?.let { collectPosts(it, canonicalUrl) }.orEmpty()
        val name = og["og:title"]?.takeIf { it.isNotBlank() } ?: handle
        val bio = og["og:description"].orEmpty()
        val avatar = og["og:image"]?.takeIf { it.startsWith("http") }

        if (posts.isEmpty() && name.isBlank() && bio.isBlank() && avatar == null) return null

        return FacebookProfileData(
            canonicalUrl = canonicalUrl.trimEnd('/'),
            pageId = handle.takeIf { it.isNotBlank() },
            name = name,
            bio = bio,
            avatarUrl = avatar,
            posts = posts.distinctBy { it.fingerprint }.sortedByDescending { it.createdAtSec },
        )
    }

    /**
     * Whether a parsed profile is worth mirroring. A profile with an identity but
     * zero readable posts is *not* — the user asked to bridge a timeline, and
     * mirroring an empty account forever is worse than telling them why.
     */
    fun hasReadableTimeline(profile: FacebookProfileData): Boolean = profile.posts.isNotEmpty()

    // ── Internals ────────────────────────────────────────────────────────────

    private fun openGraph(html: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in Regex("""<meta\b[^>]*>""", setOf(RegexOption.IGNORE_CASE)).findAll(html)) {
            val tag = m.value
            val prop = Regex("""(?:property|name)=["']([^"']+)["']""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(tag)?.groupValues?.getOrNull(1) ?: continue
            if (!prop.startsWith("og:", ignoreCase = true) && !prop.equals("description", ignoreCase = true)) continue
            val content = Regex("""content=["']([^"']*)["']""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(tag)?.groupValues?.getOrNull(1) ?: continue
            out[prop.lowercase()] = FacebookHtmlParser.unescapeHtml(content)
        }
        return out
    }

    private fun hydrationJson(html: String): kotlinx.serialization.json.JsonElement? {
        val candidates = listOf(
            Regex("""<script[^>]*id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""", DOT_ALL),
            Regex("""window\.__INITIAL_STATE__\s*=\s*(\{.*?\})\s*;?\s*</script>""", DOT_ALL),
            Regex("""window\.__PRELOADED_STATE__\s*=\s*(\{.*?\})\s*;?\s*</script>""", DOT_ALL),
        )
        for (candidate in candidates) {
            val raw = candidate.find(html)?.groupValues?.getOrNull(1) ?: continue
            runCatching { json.parseToJsonElement(raw.trim()) }.getOrNull()?.let { return it }
        }
        return null
    }

    /**
     * Walks the hydration payload looking for post-shaped objects. MySpace nests
     * them under `props.pageProps.posts`, `stream.items`, `profile.activity`, … and
     * the shape changes between deploys, so matching is by shape, not by path.
     */
    private fun collectPosts(root: kotlinx.serialization.json.JsonElement, canonicalUrl: String): List<FacebookPostData> {
        val found = mutableListOf<FacebookPostData>()
        val seenIds = HashSet<String>()

        fun visit(element: kotlinx.serialization.json.JsonElement, depth: Int) {
            if (depth > 12) return
            when (element) {
                is JsonObject -> {
                    val body = BODY_KEYS.firstNotNullOfOrNull { key ->
                        (element[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                            ?.let(::plainText)?.takeIf { it.length >= 2 }
                    }
                    if (body != null) {
                        val rawTime = TIME_KEYS.firstNotNullOfOrNull { key ->
                            (element[key] as? JsonPrimitive)?.contentOrNull
                        }
                        val id = (element["id"] as? JsonPrimitive)?.contentOrNull
                            ?: (element["postId"] as? JsonPrimitive)?.contentOrNull
                            ?: body.take(48)
                        val key = id.ifBlank { body.take(48) }
                        if (seenIds.add(key)) {
                            val permalink = (element["url"] as? JsonPrimitive)?.contentOrNull
                                ?.takeIf { it.startsWith("http") }
                            found += FacebookPostData(
                                fingerprint = fingerprint(canonicalUrl, key),
                                postId = id.ifBlank { null },
                                createdAtSec = parseTime(rawTime) ?: 0L,
                                text = body,
                                permalinkUrl = permalink,
                            )
                        }
                    }
                    element.values.forEach { visit(it, depth + 1) }
                }
                is JsonArray -> element.forEach { visit(it, depth + 1) }
                else -> Unit
            }
        }

        visit(root, 0)
        // Objects without any timestamp are almost always UI strings, not posts.
        return found.filter { it.createdAtSec > 0L }
    }

    private fun plainText(raw: String): String {
        val stripped = raw.replace(Regex("""<[^>]+>"""), " ")
        return FacebookHtmlParser.unescapeHtml(stripped)
            .replace('\u00a0', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        trimmed.toLongOrNull()?.let { value ->
            // Accept seconds, milliseconds and microseconds without guessing wrong.
            return when {
                value > 1_000_000_000_000_000L -> value / 1_000_000L
                value > 1_000_000_000_000L -> value / 1_000L
                value > 1_000_000_000L -> value
                else -> null
            }
        }
        runCatching { Instant.parse(trimmed).epochSecond }.getOrNull()?.let { return it }
        return runCatching {
            ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
        }.getOrNull()
    }

    private fun fingerprint(canonicalUrl: String, id: String): String {
        val raw = "myspace|${canonicalUrl.lowercase()}|$id"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private val DOT_ALL = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
}
