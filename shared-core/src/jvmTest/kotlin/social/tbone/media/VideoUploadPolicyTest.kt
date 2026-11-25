package social.tbone.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bridged-account video budget.
 *
 * The product rule these tests pin down: **a bridged video is downloaded at
 * 360p and the bytes that leave the device never exceed 50 MB**, while a video
 * the user picked by hand keeps its 500 MB safety ceiling.
 */
class VideoUploadPolicyTest {

    @Test
    fun bridgeProfileIs360pAnd50Megabytes() {
        val profile = VideoUploadPolicy.PROFILE_BRIDGE
        assertEquals(360, profile.maxHeight)
        assertEquals(50L * 1024L * 1024L, profile.maxBytes)
        assertEquals(50L, profile.maxMegabytes)
        assertTrue(profile.hardByteCap)
    }

    @Test
    fun manualProfileIsUnchanged() {
        val profile = VideoUploadPolicy.PROFILE_MANUAL
        assertEquals(1280, profile.maxHeight)
        assertEquals(500L * 1024L * 1024L, profile.maxBytes)
        assertFalse(profile.hardByteCap)
    }

    @Test
    fun needsTranscode_respectsTheProfileHeight() {
        // 480p is fine for a manual upload but must be downscaled for a bridge.
        assertFalse(VideoUploadPolicy.needsTranscode(480, VideoUploadPolicy.PROFILE_MANUAL))
        assertTrue(VideoUploadPolicy.needsTranscode(480, VideoUploadPolicy.PROFILE_BRIDGE))
        assertFalse(VideoUploadPolicy.needsTranscode(360, VideoUploadPolicy.PROFILE_BRIDGE))
        // Unknown height is given the benefit of the doubt.
        assertTrue(VideoUploadPolicy.needsTranscode(0, VideoUploadPolicy.PROFILE_BRIDGE))
    }

    @Test
    fun bridgeCeilingIs50MbAndUnknownSizesPass() {
        assertTrue(VideoUploadPolicy.isWithinBridgeCeiling(10L * 1024L * 1024L))
        assertTrue(VideoUploadPolicy.isWithinBridgeCeiling(50L * 1024L * 1024L))
        assertFalse(VideoUploadPolicy.isWithinBridgeCeiling(50L * 1024L * 1024L + 1L))
        // -1 / 0 means "the provider did not tell us" — do not reject on that.
        assertTrue(VideoUploadPolicy.isWithinBridgeCeiling(0L))
    }

    @Test
    fun targetVideoBitrate_fitsTheBudgetForATypicalClip() {
        // A 60 s clip inside 50 MB: (50 MB * 8 / 1000) * 0.96 - 64 kbps * 60 s
        // ≈ 398 813 kbit over 60 s ≈ 6647 kbit/s, clamped to the 2500 kbit/s ceiling.
        val kbps = VideoUploadPolicy.targetVideoBitrateKbps(
            durationSeconds = 60,
            maxBytes = VideoUploadPolicy.BRIDGE_MAX_BYTES,
        )
        assertEquals(VideoUploadPolicy.MAX_VIDEO_KBPS, kbps)
        // And the resulting estimate really does fit.
        val estimatedBits = (kbps + VideoUploadPolicy.AUDIO_KBPS) * 60L * 1000L
        assertTrue(estimatedBits / 8L <= VideoUploadPolicy.BRIDGE_MAX_BYTES)
    }

    @Test
    fun targetVideoBitrate_shrinksForLongClips() {
        // 10 minutes has to fit in the same 50 MB, so the bitrate must collapse.
        val kbps = VideoUploadPolicy.targetVideoBitrateKbps(
            durationSeconds = 600,
            maxBytes = VideoUploadPolicy.BRIDGE_MAX_BYTES,
        )
        assertTrue("expected a small bitrate, got $kbps", kbps < 700)
        assertTrue(kbps >= VideoUploadPolicy.MIN_VIDEO_KBPS)
        val estimatedBytes = ((kbps + VideoUploadPolicy.AUDIO_KBPS) * 600L * 1000L) / 8L
        assertTrue(estimatedBytes <= VideoUploadPolicy.BRIDGE_MAX_BYTES)
    }

    @Test
    fun targetVideoBitrate_neverGoesBelowWatchable() {
        // A 4-hour stream still gets a floor rather than a smear.
        val kbps = VideoUploadPolicy.targetVideoBitrateKbps(
            durationSeconds = 14_400,
            maxBytes = VideoUploadPolicy.BRIDGE_MAX_BYTES,
        )
        assertEquals(VideoUploadPolicy.MIN_VIDEO_KBPS, kbps)
    }

    @Test
    fun targetVideoBitrate_fallsBackWhenDurationIsUnknown() {
        assertEquals(
            VideoUploadPolicy.FALLBACK_VIDEO_KBPS,
            VideoUploadPolicy.targetVideoBitrateKbps(0, VideoUploadPolicy.BRIDGE_MAX_BYTES),
        )
        assertEquals(
            VideoUploadPolicy.FALLBACK_VIDEO_KBPS,
            VideoUploadPolicy.PROFILE_BRIDGE.targetBitrateKbps(0),
        )
    }
}
