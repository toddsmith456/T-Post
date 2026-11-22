package social.tbone.media

import social.tbone.media.blossom.BlossomServerUrl
import java.net.URI
import java.security.MessageDigest

/**
 * Parses and validates an existing Blossom (or direct media) URL so users can
 * add external Blossom links straight into their MEDIA gallery as tracked files.
 *
 * Pure Kotlin (no android.* dependencies) so it is JVM unit-tested.
 */
object BlossomLinkParser {

    data class ParsedBlossomLink(
        val url: String,
        val server: String,
        val sha256: String,
        val suggestedName: String,
        val extension: String,
        val guessedMime: String,
    )

    fun parse(rawInput: String, customName: String? = null): ParsedBlossomLink? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val withScheme = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.contains("://") -> return null // reject non-http schemes
            trimmed.contains('.') && trimmed.contains('/') -> "https://$trimmed"
            else -> return null
        }

        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase()?.takeIf { it.contains('.') } ?: return null
        val path = uri.rawPath.orEmpty().trimEnd('/')
        if (path.isEmpty() || path == "/") return null

        val normalizedUrl = uri.toString()
        val server = BlossomServerUrl.normalize(host) ?: "https://$host"

        val lastSegment = path.substringAfterLast('/').substringBefore('?').trim()
        val baseSegment = lastSegment.substringBefore('.')
        val extractedHash = baseSegment.lowercase()
            .takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }

        val sha256 = extractedHash ?: sha256Hex(normalizedUrl)
        val rawExt = if (lastSegment.contains('.')) {
            lastSegment.substringAfterLast('.').lowercase().take(12)
                .takeIf { it.all { c -> c.isLetterOrDigit() } }
                .orEmpty()
        } else {
            ""
        }

        val cleanedCustom = customName?.trim()
            ?.replace(Regex("[\\u0000-\\u001F]"), "")
            ?.takeIf { it.isNotEmpty() }

        val suggestedName = when {
            cleanedCustom != null -> {
                if (rawExt.isNotEmpty() && !cleanedCustom.contains('.')) "$cleanedCustom.$rawExt"
                else cleanedCustom
            }
            extractedHash != null -> {
                val shortHash = extractedHash.take(12)
                if (rawExt.isNotEmpty()) "blossom-$shortHash.$rawExt" else "blossom-$shortHash"
            }
            lastSegment.isNotBlank() -> lastSegment.take(80)
            else -> "blossom-${sha256.take(12)}"
        }

        val guessedMime = FileKinds.mimeFor(null, suggestedName)
        return ParsedBlossomLink(
            url = normalizedUrl,
            server = server,
            sha256 = sha256,
            suggestedName = suggestedName,
            extension = rawExt,
            guessedMime = guessedMime,
        )
    }

    /** Resolves an extension from an HTTP Content-Type header when the URL lacked one. */
    fun extensionFromMime(mime: String?): String {
        val clean = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when (clean) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/avif" -> "avif"
            "image/svg+xml" -> "svg"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/ogg", "audio/opus" -> "ogg"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/flac" -> "flac"
            "audio/mp4", "audio/m4a" -> "m4a"
            "application/pdf" -> "pdf"
            "application/zip" -> "zip"
            "text/plain" -> "txt"
            else -> ""
        }
    }

    private fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
