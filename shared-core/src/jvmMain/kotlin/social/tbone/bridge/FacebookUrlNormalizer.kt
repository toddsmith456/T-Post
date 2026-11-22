package social.tbone.bridge

import java.net.URI
import java.net.URLDecoder

/**
 * Normalizes user-entered Facebook profile identifiers (handles, mobile links,
 * desktop links, profile.php?id=... links, /people/Name/ID/ links) into a clean
 * canonical `https://www.facebook.com/...` URL.
 *
 * Pure Kotlin (no android.* dependencies) so it is trivially JVM unit-tested.
 */
object FacebookUrlNormalizer {

    private val ALLOWED_HOSTS = setOf(
        "facebook.com",
        "www.facebook.com",
        "m.facebook.com",
        "mbasic.facebook.com",
        "web.facebook.com",
        "mobile.facebook.com",
        "touch.facebook.com",
        "fb.com",
        "www.fb.com",
        "m.fb.com",
    )

    private val IGNORED_FIRST_SEGMENTS = setOf(
        "home.php",
        "login",
        "login.php",
        "watch",
        "marketplace",
        "notifications",
        "messages",
        "settings",
        "help",
        "policies",
        "privacy",
        "sharer",
        "sharer.php",
        "dialog",
        "plugins",
    )

    private val HANDLE_REGEX = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val NUMERIC_ID_REGEX = Regex("^[0-9]{1,30}$")

    /**
     * Returns a canonical `https://www.facebook.com/...` URL or `null` if [raw]
     * is empty or cannot be interpreted as a Facebook profile/page target.
     */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        // Bare handle or @handle (no slashes, no scheme, no domain dots like example.com)
        if (!trimmed.contains('/') && !trimmed.contains(':')) {
            val handle = trimmed.removePrefix("@").trim()
            if (handle.isEmpty()) return null
            if (NUMERIC_ID_REGEX.matches(handle)) {
                return "https://www.facebook.com/profile.php?id=$handle"
            }
            // Reject things that look like non-Facebook domains (e.g. "twitter.com")
            val lower = handle.lowercase()
            if (lower in ALLOWED_HOSTS) return null
            if (lower.endsWith(".com") || lower.endsWith(".org") || lower.endsWith(".net") || lower.endsWith(".io")) {
                return null
            }
            return if (HANDLE_REGEX.matches(handle)) {
                "https://www.facebook.com/$handle"
            } else {
                null
            }
        }

        val withScheme = when {
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }

        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in ALLOWED_HOSTS) return null

        val rawPath = (uri.rawPath ?: "").trim('/')
        val segments = rawPath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null

        val first = segments[0]
        val firstLower = first.lowercase()

        // profile.php?id=123456789
        if (firstLower == "profile.php") {
            val id = extractQueryParam(uri.rawQuery, "id")?.trim()
            if (id.isNullOrEmpty() || !NUMERIC_ID_REGEX.matches(id)) return null
            return "https://www.facebook.com/profile.php?id=$id"
        }

        // /p/Name-1000... or /people/Name/1000...
        if ((firstLower == "people" || firstLower == "pages") && segments.size >= 3) {
            val maybeId = segments.last()
            if (NUMERIC_ID_REGEX.matches(maybeId)) {
                return "https://www.facebook.com/profile.php?id=$maybeId"
            }
            return "https://www.facebook.com/${segments.joinToString("/")}"
        }
        if (firstLower == "p" && segments.size >= 2) {
            return "https://www.facebook.com/p/${segments[1]}"
        }

        // /pg/<slug>/posts/ -> /<slug>
        if (firstLower == "pg" && segments.size >= 2) {
            val slug = segments[1]
            return if (HANDLE_REGEX.matches(slug)) "https://www.facebook.com/$slug" else null
        }

        if (firstLower in IGNORED_FIRST_SEGMENTS) return null

        // Standard username/page handle: strip trailing /posts, /about, /photos, query params
        val cleanHandle = first.removePrefix("@")
        if (!HANDLE_REGEX.matches(cleanHandle)) return null
        return "https://www.facebook.com/$cleanHandle"
    }

    /**
     * Short display handle extracted from a normalized URL (e.g. `NASA` or `id:100044561550831`).
     */
    fun displayHandle(canonicalUrl: String): String {
        val uri = runCatching { URI(canonicalUrl) }.getOrNull() ?: return canonicalUrl
        val path = (uri.rawPath ?: "").trim('/')
        if (path.equals("profile.php", ignoreCase = true)) {
            val id = extractQueryParam(uri.rawQuery, "id")
            if (!id.isNullOrBlank()) return "id:$id"
        }
        return path.ifBlank { canonicalUrl }
    }

    private fun extractQueryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            if (k == key) {
                val v = if (idx >= 0) pair.substring(idx + 1) else ""
                return runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            }
        }
        return null
    }
}
