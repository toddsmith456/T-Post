package social.tbone.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.net.URI

/**
 * Extracts media URLs from Android Share Intents / pasted text and constructs
 * yt-dlp + FFmpeg arguments identical in capability to DBase Downloader
 * (1,750+ supported sites, video/audio format & quality selection, metadata
 * embedding, and Tor proxy forwarding).
 */
object LinkedMediaCommandBuilder {

    private val URL_REGEX = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCT = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"')
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Extracts the first valid http(s) URL from arbitrary shared or pasted text
     * (e.g. YouTube / TikTok / X share sheets that include a title before the URL).
     */
    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        for (match in URL_REGEX.findAll(rawText.trim())) {
            val cleaned = match.value.trimEnd(*TRAILING_PUNCT)
            val parsed = runCatching { URI(cleaned) }.getOrNull() ?: continue
            val scheme = parsed.scheme?.lowercase() ?: continue
            val host = parsed.host?.lowercase() ?: continue
            if ((scheme == "http" || scheme == "https") && host.contains('.')) {
                return cleaned
            }
        }
        return null
    }

    /** Human-friendly provider badge from a yt-dlp extractor key or URL host. */
    fun friendlyProviderName(extractor: String?, url: String): String {
        val key = extractor.orEmpty().lowercase()
        val host = runCatching { URI(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        val probe = "$key $host"
        return when {
            "youtube" in probe || "youtu.be" in probe -> "YouTube"
            "tiktok" in probe -> "TikTok"
            "instagram" in probe -> "Instagram"
            "twitter" in probe || host == "x.com" || host.endsWith(".x.com") -> "X / Twitter"
            "reddit" in probe || "redd.it" in probe -> "Reddit"
            "twitch" in probe -> "Twitch"
            "soundcloud" in probe -> "SoundCloud"
            "vimeo" in probe -> "Vimeo"
            "facebook" in probe || "fb.watch" in probe -> "Facebook"
            "bluesky" in probe || "bsky.app" in probe -> "Bluesky"
            "bandcamp" in probe -> "Bandcamp"
            "rumble" in probe -> "Rumble"
            "odysee" in probe || "lbry" in probe -> "Odysee"
            "peertube" in probe -> "PeerTube"
            "mastodon" in probe -> "Mastodon"
            "telegram" in probe || "t.me" in probe -> "Telegram"
            "dailymotion" in probe -> "Dailymotion"
            "bilibili" in probe -> "Bilibili"
            "pinterest" in probe -> "Pinterest"
            "mixcloud" in probe -> "Mixcloud"
            "linkedin" in probe -> "LinkedIn"
            "threads" in probe -> "Threads"
            "kick.com" in probe -> "Kick"
            "spotify" in probe -> "Spotify"
            extractor?.isNotBlank() == true && !extractor.equals("generic", ignoreCase = true) ->
                extractor.replaceFirstChar { it.uppercase() }
            host.isNotBlank() -> host
            else -> "Direct Media"
        }
    }

    /**
     * Builds the ordered `yt-dlp` option pairs `(flag, valueOrNull)` used by BOTH
     * `youtubedl-android` (`YoutubeDLRequest.addOption`) and desktop/Alpine CLI
     * `ProcessBuilder`.
     */
    fun buildOptionPairs(
        request: LinkedMediaDownloadRequest,
        outputTemplate: String,
        proxyUrl: String? = null,
        ffmpegLocation: String? = null,
    ): List<Pair<String, String?>> {
        val opts = mutableListOf<Pair<String, String?>>()

        opts += "--no-playlist" to null
        opts += "--no-mtime" to null
        opts += "--no-warnings" to null
        opts += "--newline" to null
        opts += "--restrict-filenames" to null
        opts += "--trim-filenames" to "120"
        opts += "--embed-metadata" to null
        opts += "-o" to outputTemplate

        if (!proxyUrl.isNullOrBlank()) {
            opts += "--proxy" to proxyUrl
        }
        if (!ffmpegLocation.isNullOrBlank()) {
            opts += "--ffmpeg-location" to ffmpegLocation
        }

        val explicitId = request.explicitFormatId?.trim()?.takeIf { it.isNotEmpty() }

        when (request.mediaType) {
            LinkedMediaType.AUDIO -> {
                opts += "-f" to (explicitId ?: "bestaudio/best")
                opts += "-x" to null
                if (request.audioFormat != LinkedAudioFormat.ORIGINAL) {
                    opts += "--audio-format" to request.audioFormat.id
                }
                opts += "--audio-quality" to request.audioQuality.ytDlpQualityArg
            }

            LinkedMediaType.VIDEO -> {
                // The 720p ceiling is enforced here, in the one place that builds
                // the selector, so no UI path can request a bigger file.
                val cappedExplicitId = explicitId?.takeIf {
                    request.explicitFormatHeight == null ||
                        request.explicitFormatHeight <= LinkedVideoQuality.MAX_SUPPORTED_HEIGHT
                }
                val formatSelector = buildVideoFormatSelector(
                    quality = request.videoQuality,
                    format = request.videoFormat,
                    explicitFormatId = cappedExplicitId,
                )
                opts += "-f" to formatSelector
                when (request.videoFormat) {
                    LinkedVideoFormat.MP4 -> {
                        opts += "--merge-output-format" to "mp4"
                        opts += "--remux-video" to "mp4"
                    }
                    LinkedVideoFormat.WEBM -> {
                        opts += "--merge-output-format" to "webm"
                    }
                    LinkedVideoFormat.ORIGINAL -> Unit
                }
                // Prefer the smaller of two streams at the same height.
                opts += "-S" to "res:${LinkedVideoQuality.clampHeight(request.videoQuality.maxHeight)},+size"
            }
        }

        return opts
    }

    /** Flattens [buildOptionPairs] + target URL into a flat CLI argv list. */
    fun buildCliArgs(
        request: LinkedMediaDownloadRequest,
        outputTemplate: String,
        proxyUrl: String? = null,
        ffmpegLocation: String? = null,
    ): List<String> {
        val argv = mutableListOf<String>()
        for ((flag, value) in buildOptionPairs(request, outputTemplate, proxyUrl, ffmpegLocation)) {
            argv += flag
            if (value != null) argv += value
        }
        argv += request.url.trim()
        return argv
    }

    /**
     * Builds the `-f` selector string for video downloads, always merging best audio.
     *
     * [quality] is clamped to [LinkedVideoQuality.MAX_SUPPORTED_HEIGHT] so a stale
     * saved preference (e.g. the removed `"1080p"` id) can never widen the filter.
     */
    fun buildVideoFormatSelector(
        quality: LinkedVideoQuality,
        format: LinkedVideoFormat,
        explicitFormatId: String? = null,
    ): String {
        if (!explicitFormatId.isNullOrBlank()) {
            // If user picked a video-only stream ID, merge bestaudio automatically.
            return "$explicitFormatId+bestaudio/$explicitFormatId/best"
        }
        val cap = LinkedVideoQuality.clampHeight(quality.maxHeight)
        val heightFilter = "[height<=$cap]"
        return when (format) {
            LinkedVideoFormat.MP4 ->
                "bestvideo$heightFilter[ext=mp4]+bestaudio[ext=m4a]/" +
                    "bestvideo$heightFilter+bestaudio/" +
                    "best$heightFilter[ext=mp4]/best$heightFilter/best"

            LinkedVideoFormat.WEBM ->
                "bestvideo$heightFilter[ext=webm]+bestaudio[ext=webm]/" +
                    "bestvideo$heightFilter+bestaudio/" +
                    "best$heightFilter[ext=webm]/best$heightFilter/best"

            LinkedVideoFormat.ORIGINAL ->
                "bestvideo$heightFilter+bestaudio/best$heightFilter/best"
        }
    }

    /**
     * Parses `yt-dlp --dump-single-json` output into [LinkedMediaInfo].
     * Used on Desktop/Alpine directly and available as a pure-JVM parser everywhere.
     */
    fun parseYtDlpDumpJson(rawJson: String, fallbackUrl: String): LinkedMediaInfo {
        val trimmed = rawJson.trim()
        val obj = json.parseToJsonElement(trimmed).jsonObject
        val title = obj.str("title").orEmpty().ifBlank { "media" }
        val uploader = obj.str("uploader") ?: obj.str("channel") ?: obj.str("creator") ?: ""
        val duration = obj.numLong("duration")
        val thumbnail = obj.str("thumbnail")
        val extractor = obj.str("extractor_key") ?: obj.str("extractor") ?: ""
        val webpageUrl = obj.str("webpage_url") ?: fallbackUrl

        val rawFormats = (obj["formats"] as? JsonArray).orEmpty()
        val parsedFormats = rawFormats.mapNotNull { el ->
            val fo = el as? JsonObject ?: return@mapNotNull null
            val id = fo.str("format_id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val ext = fo.str("ext").orEmpty()
            // Skip storyboard/mhtml image strips that yt-dlp emits for YouTube.
            if (ext.equals("mhtml", ignoreCase = true) || ext.equals("none", ignoreCase = true)) {
                return@mapNotNull null
            }
            val vcodec = fo.str("vcodec").orEmpty()
            val acodec = fo.str("acodec").orEmpty()
            if (vcodec.equals("none", ignoreCase = true) && acodec.equals("none", ignoreCase = true)) {
                return@mapNotNull null
            }
            LinkedMediaFormatOption(
                formatId = id,
                ext = ext,
                resolution = fo.str("resolution").orEmpty(),
                height = fo.numInt("height"),
                width = fo.numInt("width"),
                fps = fo.numInt("fps"),
                vcodec = vcodec,
                acodec = acodec,
                abrKbps = fo.numInt("abr") ?: fo.numInt("tbr"),
                filesizeBytes = fo.numLong("filesize") ?: fo.numLong("filesize_approx"),
                formatNote = fo.str("format_note").orEmpty(),
            )
        }.sortedWith(
            compareByDescending<LinkedMediaFormatOption> { it.hasVideo }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.abrKbps ?: 0 }
        )

        return LinkedMediaInfo(
            url = fallbackUrl,
            title = title,
            uploader = uploader,
            durationSeconds = duration,
            thumbnailUrl = thumbnail,
            extractor = extractor,
            providerName = friendlyProviderName(extractor, webpageUrl),
            webpageUrl = webpageUrl,
            formats = parsedFormats,
        )
    }

    /** Creates a clean, Blossom-friendly display filename from media title + extension. */
    fun sanitizeDisplayFilename(title: String?, extension: String): String {
        val ext = extension.trim().trimStart('.').lowercase()
        val base = title.orEmpty()
            .replace(Regex("""[\\/:*?"<>|\r\n\t]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(80)
            .trimEnd('.', ' ')
            .ifBlank { "tpost-media" }
        return if (ext.isNotBlank() && !base.lowercase().endsWith(".$ext")) "$base.$ext" else base
    }

    /** Resolves exact MIME type for a downloaded output file. */
    fun mimeForDownloadedFile(filename: String, request: LinkedMediaDownloadRequest): String {
        val ext = filename.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> if (request.mediaType == LinkedMediaType.AUDIO) "audio/webm" else "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "ogg", "oga" -> "audio/ogg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "aac" -> "audio/aac"
            else -> FileKinds.mimeFor(null, filename)
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.numLong(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.doubleOrNull?.toLong()
    }

    private fun JsonObject.numInt(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.doubleOrNull?.toInt()
    }
}
