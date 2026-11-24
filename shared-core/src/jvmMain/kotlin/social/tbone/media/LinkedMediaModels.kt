package social.tbone.media

import kotlinx.serialization.Serializable

/** Whether to download video (with merged audio) or audio-only from a media URL. */
@Serializable
enum class LinkedMediaType(val id: String, val label: String) {
    VIDEO("video", "Video"),
    AUDIO("audio", "Audio"),
    ;

    companion object {
        fun fromId(id: String?): LinkedMediaType =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: VIDEO
    }
}

/** Output container format when downloading video. */
@Serializable
enum class LinkedVideoFormat(
    val id: String,
    val label: String,
    val extension: String,
    val mime: String,
) {
    MP4("mp4", "MP4", "mp4", "video/mp4"),
    WEBM("webm", "WebM", "webm", "video/webm"),
    ORIGINAL("original", "Original", "", "video/mp4"),
    ;

    companion object {
        fun fromId(id: String?): LinkedVideoFormat =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MP4
    }
}

/** Output codec/container format when extracting audio. */
@Serializable
enum class LinkedAudioFormat(
    val id: String,
    val label: String,
    val extension: String,
    val mime: String,
) {
    MP3("mp3", "MP3", "mp3", "audio/mpeg"),
    M4A("m4a", "M4A", "m4a", "audio/mp4"),
    OPUS("opus", "Opus", "opus", "audio/opus"),
    ORIGINAL("original", "Original", "", "audio/mp4"),
    ;

    companion object {
        fun fromId(id: String?): LinkedAudioFormat =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MP3
    }
}

/** Target maximum video height (yt-dlp merges best matching audio automatically). */
@Serializable
enum class LinkedVideoQuality(
    val id: String,
    val label: String,
    val maxHeight: Int?,
) {
    BEST("best", "Best", null),
    P2160("2160p", "2160p (4K)", 2160),
    P1440("1440p", "1440p", 1440),
    P1080("1080p", "1080p", 1080),
    P720("720p", "720p", 720),
    P480("480p", "480p", 480),
    P360("360p", "360p", 360),
    ;

    companion object {
        fun fromId(id: String?): LinkedVideoQuality =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BEST
    }
}

/** Target audio bitrate/quality when extracting audio via yt-dlp + FFmpeg. */
@Serializable
enum class LinkedAudioQuality(
    val id: String,
    val label: String,
    val ytDlpQualityArg: String,
) {
    BEST("best", "Best", "0"),
    K320("320k", "320 kbps", "320K"),
    K192("192k", "192 kbps", "192K"),
    K128("128k", "128 kbps", "128K"),
    K96("96k", "96 kbps", "96K"),
    ;

    companion object {
        fun fromId(id: String?): LinkedAudioQuality =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BEST
    }
}

/** One selectable stream/format reported by yt-dlp metadata extraction. */
@Serializable
data class LinkedMediaFormatOption(
    val formatId: String,
    val ext: String = "",
    val resolution: String = "",
    val height: Int? = null,
    val width: Int? = null,
    val fps: Int? = null,
    val vcodec: String = "",
    val acodec: String = "",
    val abrKbps: Int? = null,
    val filesizeBytes: Long? = null,
    val formatNote: String = "",
) {
    val hasVideo: Boolean
        get() = vcodec.isNotBlank() && !vcodec.equals("none", ignoreCase = true)

    val hasAudio: Boolean
        get() = acodec.isNotBlank() && !acodec.equals("none", ignoreCase = true)

    val displayLabel: String
        get() = buildString {
            when {
                hasVideo && height != null && height > 0 -> {
                    append("${height}p")
                    if (fps != null && fps > 30) append("${fps}")
                }
                hasVideo && resolution.isNotBlank() -> append(resolution)
                hasAudio && abrKbps != null && abrKbps > 0 -> append("${abrKbps}kbps audio")
                formatNote.isNotBlank() -> append(formatNote)
                else -> append(formatId)
            }
            if (ext.isNotBlank()) append(" · ${ext.lowercase()}")
            if (hasVideo && !hasAudio) append(" +audio")
            filesizeBytes?.takeIf { it > 0L }?.let { bytes ->
                append(" · ${MediaFormat.bytes(bytes)}")
            }
        }
}

/** Extracted metadata preview for a pasted or shared media URL. */
@Serializable
data class LinkedMediaInfo(
    val url: String,
    val title: String,
    val uploader: String = "",
    val durationSeconds: Long? = null,
    val thumbnailUrl: String? = null,
    val extractor: String = "",
    val providerName: String = "",
    val webpageUrl: String = url,
    val formats: List<LinkedMediaFormatOption> = emptyList(),
) {
    val availableHeights: List<Int>
        get() = formats
            .filter { it.hasVideo && (it.height ?: 0) > 0 }
            .mapNotNull { it.height }
            .distinct()
            .sortedDescending()

    val formattedDuration: String?
        get() {
            val total = durationSeconds?.takeIf { it > 0L } ?: return null
            val hours = total / 3600L
            val mins = (total % 3600L) / 60L
            val secs = total % 60L
            return if (hours > 0L) "%d:%02d:%02d".format(hours, mins, secs)
            else "%d:%02d".format(mins, secs)
        }
}

/** Complete download + Blossom upload request constructed by the UI. */
@Serializable
data class LinkedMediaDownloadRequest(
    val url: String,
    val mediaType: LinkedMediaType = LinkedMediaType.VIDEO,
    val videoFormat: LinkedVideoFormat = LinkedVideoFormat.MP4,
    val audioFormat: LinkedAudioFormat = LinkedAudioFormat.MP3,
    val videoQuality: LinkedVideoQuality = LinkedVideoQuality.BEST,
    val audioQuality: LinkedAudioQuality = LinkedAudioQuality.BEST,
    val explicitFormatId: String? = null,
    val targetBlossomServer: String? = null,
)

/** Live stage of a linked-media download → Blossom upload pipeline. */
sealed class LinkedMediaDownloadStage {
    data object Idle : LinkedMediaDownloadStage()
    data class Initializing(val detail: String = "Initializing yt-dlp engine…") : LinkedMediaDownloadStage()
    data class Probing(val detail: String = "Fetching media info…") : LinkedMediaDownloadStage()
    data class Downloading(
        val progressPercent: Float = -1f,
        val etaSeconds: Long = -1L,
        val detail: String = "Downloading media…",
    ) : LinkedMediaDownloadStage()
    data class UploadingToBlossom(
        val filename: String,
        val server: String? = null,
    ) : LinkedMediaDownloadStage()
    data class Done(
        val blossomUrl: String,
        val filename: String,
        val server: String,
    ) : LinkedMediaDownloadStage()
    data class Error(val message: String) : LinkedMediaDownloadStage()

    val isBusy: Boolean
        get() = this is Initializing || this is Probing || this is Downloading || this is UploadingToBlossom
}
