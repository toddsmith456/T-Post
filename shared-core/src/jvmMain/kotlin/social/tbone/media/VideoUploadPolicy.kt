package social.tbone.media

/**
 * The size/quality decisions taken before a video is uploaded.
 *
 * This lives on its own, free of Android types, so the behaviour that v0.4.1
 * broke — "uploads almost no videos regardless of size or format" — is covered
 * by unit tests instead of only by trying it on a phone.
 *
 * Two distinct profiles exist:
 *  - [PROFILE_MANUAL]: a video the user picked or downloaded by hand. The cap is
 *    a safety ceiling for absurd files, not a product limit — Blossom servers
 *    enforce their own limit and report it as a 413.
 *  - [PROFILE_BRIDGE]: a video scraped from a bridged social account. These run
 *    unattended on a schedule, so the budget is hard: the *uploaded* bytes must
 *    never exceed [BRIDGE_MAX_BYTES] (50 MB) and the source is fetched at 360p
 *    in the first place, so almost nothing needs re-encoding.
 *
 * Rules that both profiles share:
 *  - A clip already at or below the target height is not re-encoded unless it is
 *    over the byte budget; re-encoding a small clip costs quality and time.
 *  - A transcode is only used when it is genuinely smaller than the original.
 *  - A finished transcode is never thrown away for exceeding the *manual* cap;
 *    it is discarded only when the original is both smaller and legal.
 */
object VideoUploadPolicy {

    /** Safety ceiling for a video the user picked by hand: 500 MB. */
    const val MAX_BYTES: Long = 500L * 1024L * 1024L

    /** Downscale target for tall sources (1080p/4K phone video) on manual uploads. */
    const val TARGET_HEIGHT: Int = 1280

    /** Hard cap for a bridged video *after* compression: 50 MB. */
    const val BRIDGE_MAX_BYTES: Long = 50L * 1024L * 1024L

    /** Bridged videos are fetched and re-encoded at 360p — small by construction. */
    const val BRIDGE_TARGET_HEIGHT: Int = 360

    /** Manual-upload profile. */
    val PROFILE_MANUAL: VideoCompressionProfile = VideoCompressionProfile(
        name = "manual",
        maxHeight = TARGET_HEIGHT,
        maxBytes = MAX_BYTES,
        hardByteCap = false,
    )

    /**
     * Bridged-account profile: 360p source, hard 50 MB ceiling after compression,
     * and a target bitrate derived from the ceiling so that a transcode lands
     * inside the budget on the first pass.
     */
    val PROFILE_BRIDGE: VideoCompressionProfile = VideoCompressionProfile(
        name = "bridge",
        maxHeight = BRIDGE_TARGET_HEIGHT,
        maxBytes = BRIDGE_MAX_BYTES,
        hardByteCap = true,
    )

    /** True when the source is taller than the upload profile (unknown height = try). */
    fun needsTranscode(displayHeight: Int): Boolean =
        displayHeight <= 0 || displayHeight > TARGET_HEIGHT

    /** True when [displayHeight] needs a re-encode under [profile]. */
    fun needsTranscode(displayHeight: Int, profile: VideoCompressionProfile): Boolean =
        displayHeight <= 0 || displayHeight > profile.maxHeight

    /** True when a finished transcode should be uploaded instead of the original bytes. */
    fun preferTranscoded(transcodedBytes: Long, originalBytes: Long): Boolean =
        transcodedBytes > 0L && (originalBytes <= 0L || transcodedBytes < originalBytes)

    /** True when a picked file is small enough to upload at all under [profile]. */
    fun isWithinCeiling(bytes: Long, profile: VideoCompressionProfile = PROFILE_MANUAL): Boolean =
        bytes <= 0L || bytes <= profile.maxBytes

    /** True when [bytes] is inside the 50 MB bridged-video budget. */
    fun isWithinBridgeCeiling(bytes: Long): Boolean = isWithinCeiling(bytes, PROFILE_BRIDGE)

    /**
     * Video bitrate (kbit/s) that keeps [durationSeconds] worth of video plus
     * [audioKbps] of audio inside [maxBytes], minus a 4% container/muxing margin.
     *
     * Returns [fallbackKbps] when the duration is unknown or nonsense, and never
     * returns less than [MIN_VIDEO_KBPS]: a bitrate below that is not watchable,
     * so it is better to overshoot the budget and let the caller decide.
     */
    fun targetVideoBitrateKbps(
        durationSeconds: Long,
        maxBytes: Long,
        audioKbps: Int = AUDIO_KBPS,
        fallbackKbps: Int = FALLBACK_VIDEO_KBPS,
    ): Int {
        if (durationSeconds <= 0L || maxBytes <= 0L) return fallbackKbps
        val totalKbits = (maxBytes.toDouble() * 8.0) / 1000.0
        val usable = totalKbits * (1.0 - MUX_OVERHEAD_FRACTION) - (audioKbps.toDouble() * durationSeconds)
        if (usable <= 0.0) return MIN_VIDEO_KBPS
        val kbps = (usable / durationSeconds).toInt()
        return kbps.coerceIn(MIN_VIDEO_KBPS, MAX_VIDEO_KBPS)
    }

    /** AAC audio bitrate used when compressing a video. */
    const val AUDIO_KBPS: Int = 64

    /** Used when the source duration cannot be read. Comfortable at 360p. */
    const val FALLBACK_VIDEO_KBPS: Int = 550

    /** Below this a video is a smear rather than a picture. */
    const val MIN_VIDEO_KBPS: Int = 140

    /** Above this the 50 MB budget is unreachable anyway. */
    const val MAX_VIDEO_KBPS: Int = 2_500

    /** Fraction of the byte budget reserved for container/quantiser drift. */
    private const val MUX_OVERHEAD_FRACTION: Double = 0.04
}

/**
 * A resolved compression profile: how tall, how large, and whether the byte cap
 * is advisory (manual uploads) or hard (scheduled bridge syncs).
 */
data class VideoCompressionProfile(
    val name: String,
    val maxHeight: Int,
    val maxBytes: Long,
    val hardByteCap: Boolean,
) {
    val maxMegabytes: Long get() = maxBytes / (1024L * 1024L)

    /** Target bitrate for a source of [durationSeconds]. */
    fun targetBitrateKbps(durationSeconds: Long): Int =
        VideoUploadPolicy.targetVideoBitrateKbps(
            durationSeconds = durationSeconds,
            maxBytes = maxBytes,
            fallbackKbps = if (maxHeight <= VideoUploadPolicy.BRIDGE_TARGET_HEIGHT) {
                VideoUploadPolicy.FALLBACK_VIDEO_KBPS
            } else {
                VideoUploadPolicy.FALLBACK_VIDEO_KBPS * 3
            },
        )
}
