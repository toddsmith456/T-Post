package social.tbone.bridge

import java.net.URI

/**
 * Normalizes user-entered handles and profile/channel URLs across all supported
 * [BridgePlatform]s (`FACEBOOK`, `BLUESKY`, `SUBSTACK`, `MYSPACE`, `TELEGRAM`,
 * `HARBOR`), and auto-detects the platform when a user pastes a full URL.
 *
 * Harbor (FUTO's Polycentric-Protocol network) has no handle system: an
 * identity is a 64-hex SHA-256 key that lives on a server the user chooses, so
 * its canonical form is `"<server-url>|<64-hex identity>"`.
 *
 * Mastodon / Fediverse detection was removed in 0.8.4 along with the platform
 * itself; the `@user@host` and `https://host/@user` shapes stay recognised as
 * *nothing* now, so such a paste falls back to the caller's default platform and
 * fails loudly instead of silently creating a bridge that can never sync.
 *
 * Pure Kotlin (no android.* dependencies) so every platform normalization case
 * is JVM unit-tested.
 */
object SocialBridgeUrlNormalizer {

    /**
     * Auto-detects the most likely [BridgePlatform] from a pasted URL or
     * qualified handle. Returns `null` for bare ambiguous usernames (like `NASA`).
     */
    fun detectPlatform(rawInput: String): BridgePlatform? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()

        return when {
            // A bare 64-hex string or "<server>|<64-hex>" can only be a Harbor target.
            HARBOR_IDENTITY_REGEX.matches(lower) || normalizeHarbor(trimmed) != null -> BridgePlatform.HARBOR
            lower.contains("facebook.com/") || lower.contains("fb.com/") || lower.contains("fb.me/") ->
                BridgePlatform.FACEBOOK
            lower.contains("bsky.app/") || lower.endsWith(".bsky.social") || lower.startsWith("did:plc:") || lower.startsWith("did:web:") ->
                BridgePlatform.BLUESKY
            lower.contains("t.me/") || lower.contains("telegram.me/") || lower.contains("telegram.dog/") ->
                BridgePlatform.TELEGRAM
            lower.contains("substack.com") ->
                BridgePlatform.SUBSTACK
            lower.contains("myspace.com/") ->
                BridgePlatform.MYSPACE
            else -> null
        }
    }

    /**
     * Normalizes [rawInput] for [platform] into a stable canonical HTTPS URL, or
     * returns `null` if the input is not valid for that platform.
     */
    fun normalize(platform: BridgePlatform, rawInput: String): String? = when (platform) {
        BridgePlatform.FACEBOOK -> FacebookUrlNormalizer.normalize(rawInput)
        BridgePlatform.BLUESKY -> normalizeBluesky(rawInput)?.let { "https://bsky.app/profile/$it" }
        BridgePlatform.SUBSTACK -> normalizeSubstackPublication(rawInput)
        BridgePlatform.MYSPACE -> normalizeMySpaceProfile(rawInput)
        BridgePlatform.TELEGRAM -> normalizeTelegramChannel(rawInput)?.let { "https://t.me/s/$it" }
        BridgePlatform.HARBOR -> normalizeHarbor(rawInput)
    }

    /** Extracts a compact display handle (without platform prefix) for UI cards. */
    fun displayHandle(platform: BridgePlatform, canonicalUrl: String): String = when (platform) {
        BridgePlatform.FACEBOOK -> FacebookUrlNormalizer.displayHandle(canonicalUrl)
        BridgePlatform.BLUESKY -> extractBlueskyActor(canonicalUrl) ?: canonicalUrl
        BridgePlatform.SUBSTACK -> SubstackBridgeParser.publicationName(canonicalUrl)
        BridgePlatform.MYSPACE -> canonicalUrl.trimEnd('/').substringAfterLast('/').ifBlank { canonicalUrl }
        BridgePlatform.TELEGRAM -> normalizeTelegramChannel(canonicalUrl) ?: canonicalUrl
        BridgePlatform.HARBOR -> harborDisplayHandle(canonicalUrl)
    }

    // ── Bluesky ──────────────────────────────────────────────────────────────

    /**
     * Extracts a normalized Bluesky actor handle or DID from user input or a
     * `https://bsky.app/profile/<actor>` URL.
     */
    fun normalizeBluesky(rawInput: String): String? {
        var s = rawInput.trim()
        if (s.isEmpty()) return null

        if (s.startsWith("http://", ignoreCase = true) ||
            s.startsWith("https://", ignoreCase = true) ||
            s.lowercase().startsWith("bsky.app/")
        ) {
            val withScheme = if (s.contains("://")) s else "https://$s"
            val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (host != "bsky.app" && host != "www.bsky.app") return null
            val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
            if (segments.size < 2 || !segments[0].equals("profile", ignoreCase = true)) return null
            s = segments[1]
        }

        s = s.trimStart('@').trim().lowercase()
        if (s.isEmpty() || s.contains('/') || s.contains(' ')) return null

        if (s.startsWith("did:plc:") || s.startsWith("did:web:")) {
            return s.takeIf { it.length > 10 }
        }

        // Bare single-label handle like "alice" -> "alice.bsky.social"
        if (!s.contains('.')) {
            if (!Regex("""^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$""").matches(s)) return null
            s = "$s.bsky.social"
        }

        // Valid domain-style ATProto handle (e.g. bsky.app, alice.bsky.social, nytimes.com)
        if (!Regex("""^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$""").matches(s)) {
            return null
        }
        return s
    }

    fun extractBlueskyActor(canonicalUrl: String): String? = normalizeBluesky(canonicalUrl)

    // ── Substack ─────────────────────────────────────────────────────────────

    /**
     * Normalizes a Substack publication into its canonical base URL, which is what
     * the fetcher appends `/feed` and `/api/v1/archive` to.
     *
     * Accepted inputs:
     *  - `newsletter` / `@newsletter` → `https://newsletter.substack.com`
     *  - `newsletter.substack.com` → `https://newsletter.substack.com`
     *  - `https://newsletter.substack.com/p/some-post` → publication root
     *  - `https://substack.com/@someone` → `https://substack.com/@someone`
     *  - a custom domain pasted with a scheme (`https://blog.example.com`) is kept
     *    as-is: plenty of publications run on their own domain, and only the user
     *    knows that it is Substack.
     */
    fun normalizeSubstackPublication(rawInput: String): String? {
        var s = rawInput.trim()
        if (s.isEmpty()) return null

        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            val uri = runCatching { URI(s) }.getOrNull() ?: return null
            val host = uri.host?.lowercase()?.takeIf { it.contains('.') } ?: return null
            val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
            return when {
                // Substack's own profile pages: keep the @handle, it is the base for /feed.
                host.endsWith("substack.com") && segments.firstOrNull()?.startsWith("@") == true ->
                    "https://$host/${segments[0]}"
                host.endsWith("substack.com") -> "https://$host"
                // Custom domain: trust the user and treat the root as the publication.
                else -> "https://$host"
            }
        }

        s = s.removePrefix("@").trim().lowercase()
        s = s.substringBefore('/')
        if (s.isEmpty() || s.contains(' ')) return null
        return when {
            s.endsWith(".substack.com") -> "https://$s"
            Regex("""^[a-z0-9][a-z0-9-]{0,61}[a-z0-9]?$""").matches(s) -> "https://$s.substack.com"
            else -> null
        }
    }

    // ── MySpace ──────────────────────────────────────────────────────────────

    /**
     * Normalizes `tom`, `@tom`, `myspace.com/tom`, or `https://myspace.com/tom/...`
     * into `https://myspace.com/tom`.
     */
    fun normalizeMySpaceProfile(rawInput: String): String? {
        var s = rawInput.trim()
        if (s.isEmpty()) return null

        if (s.startsWith("http://", ignoreCase = true) ||
            s.startsWith("https://", ignoreCase = true) ||
            s.lowercase().startsWith("myspace.com/") ||
            s.lowercase().startsWith("www.myspace.com/")
        ) {
            val withScheme = if (s.contains("://")) s else "https://$s"
            val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (host != "myspace.com" && host != "www.myspace.com") return null
            val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
            // /<user>, /<user>/stream, /<user>/photos/… → the profile root.
            s = segments.firstOrNull() ?: return null
        }

        s = s.trimStart('@').trim().lowercase()
        if (!Regex("""^[a-z0-9][a-z0-9_.-]{1,63}$""").matches(s)) return null
        return "https://myspace.com/$s"
    }

    // ── Telegram Public Channels ─────────────────────────────────────────────

    /**
     * Extracts a public Telegram channel username from `durov`, `@durov`,
     * `t.me/durov`, `https://t.me/s/durov`, or `https://telegram.me/durov`.
     */
    fun normalizeTelegramChannel(rawInput: String): String? {
        var s = rawInput.trim()
        if (s.isEmpty()) return null

        if (s.startsWith("http://", ignoreCase = true) ||
            s.startsWith("https://", ignoreCase = true) ||
            s.lowercase().startsWith("t.me/") ||
            s.lowercase().startsWith("telegram.me/") ||
            s.lowercase().startsWith("telegram.dog/")
        ) {
            val withScheme = if (s.contains("://")) s else "https://$s"
            val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (host !in setOf("t.me", "www.t.me", "telegram.me", "www.telegram.me", "telegram.dog")) {
                return null
            }
            val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
            if (segments.isEmpty()) return null
            s = if (segments[0].equals("s", ignoreCase = true)) {
                segments.getOrNull(1) ?: return null
            } else {
                segments[0]
            }
        }

        s = s.trimStart('@').trim()
        // Reject private invite links (+hash) and invalid usernames.
        if (s.startsWith("+") || s.equals("joinchat", ignoreCase = true)) return null
        if (!Regex("""^[a-zA-Z][a-zA-Z0-9_]{3,31}$""").matches(s)) return null
        return s
    }

    // ── Harbor (FUTO — Polycentric Protocol) ────────────────────────────────

    /**
     * A parsed Harbor bridge target: the gRPC server base URL and the
     * 64-hex identity key that owns the feed.
     */
    data class HarborTarget(val serverUrl: String, val identity: String) {
        /** Canonical storage form: `"<serverUrl>|<identity>"`. */
        fun canonical(): String = "$serverUrl|$identity"
    }

    /**
     * Normalizes Harbor input into `"<server-url>|<64-hex identity>"`, or
     * returns null.
     *
     * Accepted shapes:
     *  - `server|identity` (the canonical form itself)
     *  - `server identity` / `server<TAB>identity` / two lines
     *  - a bare 64-hex identity is NOT enough — the server is required.
     */
    fun normalizeHarbor(rawInput: String): String? {
        val parts = rawInput.trim()
            .split('|', '\n', '\t')
            .flatMap { it.split(' ') }
            .filter { it.isNotBlank() }
        if (parts.size != 2) return null
        val server = normalizeHarborServer(parts[0]) ?: return null
        val identity = parts[1].trim().lowercase()
        if (!HARBOR_IDENTITY_REGEX.matches(identity)) return null
        return HarborTarget(server, identity).canonical()
    }

    /**
     * Normalizes a Harbor server base URL: `host`, `host:port`,
     * `https://host[:port]` → `scheme://host[:port]` (scheme defaults to
     * https; an explicit http:// is honoured for self-hosted/LAN servers).
     * Trailing paths are rejected — the identity travels after the `|`, not
     * in the URL.
     */
    fun normalizeHarborServer(rawInput: String): String? {
        var s = rawInput.trim().trimEnd('/')
        if (s.isEmpty()) return null
        if (!s.contains("://")) s = "https://$s"
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: "https"
        if (!uri.path.orEmpty().trim('/').isEmpty()) return null
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        return "$scheme://$host$portPart"
    }

    /** Parses a stored `"<serverUrl>|<identity>"` canonical form. */
    fun parseHarborCanonical(canonicalUrl: String): HarborTarget? {
        val idx = canonicalUrl.lastIndexOf('|')
        if (idx <= 0 || idx == canonicalUrl.length - 1) return null
        val server = canonicalUrl.substring(0, idx)
        val identity = canonicalUrl.substring(idx + 1).trim().lowercase()
        if (!HARBOR_IDENTITY_REGEX.matches(identity)) return null
        val normalizedServer = normalizeHarborServer(server) ?: return null
        return HarborTarget(normalizedServer, identity)
    }

    /** `host/abcd1234…` — compact, unambiguous handle for bridge cards. */
    fun harborDisplayHandle(canonicalUrl: String): String {
        val target = parseHarborCanonical(canonicalUrl) ?: return canonicalUrl
        val host = runCatching { URI(target.serverUrl).host }.getOrNull() ?: target.serverUrl
        return "$host/${target.identity.take(8)}…"
    }

    private val HARBOR_IDENTITY_REGEX = Regex("[0-9a-f]{64}")
}
