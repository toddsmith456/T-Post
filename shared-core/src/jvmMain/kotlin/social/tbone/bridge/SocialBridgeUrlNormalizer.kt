package social.tbone.bridge

import java.net.URI

/**
 * Normalizes user-entered handles and profile/channel URLs across all supported
 * [BridgePlatform]s (`FACEBOOK`, `BLUESKY`, `MASTODON`, `TELEGRAM`), and
 * auto-detects the platform when a user pastes a full URL or fediverse handle.
 *
 * Pure Kotlin (no android.* dependencies) so every platform normalization case
 * is JVM unit-tested.
 */
object SocialBridgeUrlNormalizer {

    data class MastodonHandle(
        val instanceHost: String,
        val username: String,
    ) {
        val canonicalUrl: String get() = "https://$instanceHost/@$username"
        val displayHandle: String get() = "@$username@$instanceHost"
    }

    /**
     * Auto-detects the most likely [BridgePlatform] from a pasted URL or
     * qualified handle. Returns `null` for bare ambiguous usernames (like `NASA`).
     */
    fun detectPlatform(rawInput: String): BridgePlatform? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()

        return when {
            lower.contains("facebook.com/") || lower.contains("fb.com/") || lower.contains("fb.me/") ->
                BridgePlatform.FACEBOOK
            lower.contains("bsky.app/") || lower.endsWith(".bsky.social") || lower.startsWith("did:plc:") || lower.startsWith("did:web:") ->
                BridgePlatform.BLUESKY
            lower.contains("t.me/") || lower.contains("telegram.me/") || lower.contains("telegram.dog/") ->
                BridgePlatform.TELEGRAM
            // @user@instance.tld or user@instance.tld (Fediverse handle)
            Regex("""^@?[a-zA-Z0-9_.-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$""").matches(trimmed) ->
                BridgePlatform.MASTODON
            // https://instance.tld/@user or https://instance.tld/users/user
            Regex("""^https?://[a-zA-Z0-9.-]+/(@[a-zA-Z0-9_.-]+|users/[a-zA-Z0-9_.-]+)(/.*)?$""").matches(trimmed) &&
                !lower.contains("facebook.com") && !lower.contains("bsky.app") && !lower.contains("t.me") ->
                BridgePlatform.MASTODON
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
        BridgePlatform.MASTODON -> parseMastodonHandle(rawInput)?.canonicalUrl
        BridgePlatform.TELEGRAM -> normalizeTelegramChannel(rawInput)?.let { "https://t.me/s/$it" }
    }

    /** Extracts a compact display handle (without platform prefix) for UI cards. */
    fun displayHandle(platform: BridgePlatform, canonicalUrl: String): String = when (platform) {
        BridgePlatform.FACEBOOK -> FacebookUrlNormalizer.displayHandle(canonicalUrl)
        BridgePlatform.BLUESKY -> extractBlueskyActor(canonicalUrl) ?: canonicalUrl
        BridgePlatform.MASTODON -> parseMastodonHandle(canonicalUrl)?.displayHandle ?: canonicalUrl
        BridgePlatform.TELEGRAM -> normalizeTelegramChannel(canonicalUrl) ?: canonicalUrl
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

    // ── Mastodon / Fediverse ─────────────────────────────────────────────────

    /**
     * Parses `@user@instance.tld`, `user@instance.tld`, `https://instance.tld/@user`,
     * or `https://instance.tld/users/user` into `(instanceHost, username)`.
     */
    fun parseMastodonHandle(rawInput: String): MastodonHandle? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        // Format 1: @user@host or user@host
        val acctMatch = Regex("""^@?([a-zA-Z0-9_.-]+)@([a-zA-Z0-9.-]+\.[a-zA-Z]{2,})$""").matchEntire(trimmed)
        if (acctMatch != null) {
            val user = acctMatch.groupValues[1]
            val host = acctMatch.groupValues[2].lowercase()
            return MastodonHandle(instanceHost = host, username = user)
        }

        // Format 2: URL https://host/@user or https://host/users/user
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.takeIf { it.contains('.') } ?: return null
        val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null

        val user = when {
            segments[0].startsWith("@") && segments[0].length > 1 ->
                segments[0].removePrefix("@")
            segments.size >= 2 && segments[0].equals("users", ignoreCase = true) ->
                segments[1]
            else -> return null
        }
        if (!Regex("""^[a-zA-Z0-9_.-]+$""").matches(user)) return null
        return MastodonHandle(instanceHost = host, username = user)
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
}
