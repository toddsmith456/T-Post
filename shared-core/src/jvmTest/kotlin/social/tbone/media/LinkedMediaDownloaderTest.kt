package social.tbone.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkedMediaDownloaderTest {

    @Test
    fun extractFirstUrl_handlesShareSheetTextAndTrailingPunctuation() {
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ?si=abc123",
            LinkedMediaCommandBuilder.extractFirstUrl(
                "Check out this clip: https://youtu.be/dQw4w9WgXcQ?si=abc123!",
            ),
        )
        assertEquals(
            "https://x.com/user/status/1234567890",
            LinkedMediaCommandBuilder.extractFirstUrl(
                "Shared from X (https://x.com/user/status/1234567890).",
            ),
        )
        assertNull(LinkedMediaCommandBuilder.extractFirstUrl("just plain text without a link"))
        assertNull(LinkedMediaCommandBuilder.extractFirstUrl("javascript:alert(1)"))
    }

    @Test
    fun friendlyProviderName_recognizesMajorDbaseSupportedSites() {
        assertEquals("YouTube", LinkedMediaCommandBuilder.friendlyProviderName("Youtube", "https://youtube.com/watch?v=1"))
        assertEquals("TikTok", LinkedMediaCommandBuilder.friendlyProviderName(null, "https://www.tiktok.com/@a/video/1"))
        assertEquals("Instagram", LinkedMediaCommandBuilder.friendlyProviderName("Instagram", "https://instagram.com/reel/abc"))
        assertEquals("X / Twitter", LinkedMediaCommandBuilder.friendlyProviderName("Twitter", "https://x.com/a/status/1"))
        assertEquals("SoundCloud", LinkedMediaCommandBuilder.friendlyProviderName("Soundcloud", "https://soundcloud.com/a/b"))
        assertEquals("Reddit", LinkedMediaCommandBuilder.friendlyProviderName("Reddit", "https://v.redd.it/xyz"))
        assertEquals("Bluesky", LinkedMediaCommandBuilder.friendlyProviderName(null, "https://bsky.app/profile/a/post/1"))
    }

    @Test
    fun buildCliArgs_videoMp41080pWithTorProxy() {
        val req = LinkedMediaDownloadRequest(
            url = "https://www.youtube.com/watch?v=test123",
            mediaType = LinkedMediaType.VIDEO,
            videoFormat = LinkedVideoFormat.MP4,
            videoQuality = LinkedVideoQuality.P1080,
        )
        val args = LinkedMediaCommandBuilder.buildCliArgs(
            request = req,
            outputTemplate = "/tmp/%(title)s.%(ext)s",
            proxyUrl = "socks5h://127.0.0.1:9050",
        )
        assertTrue(args.contains("--no-playlist"))
        assertTrue(args.contains("--restrict-filenames"))
        assertTrue(args.contains("--proxy"))
        assertTrue(args.contains("socks5h://127.0.0.1:9050"))
        assertTrue(args.contains("--merge-output-format"))
        assertTrue(args.contains("mp4"))
        val fIdx = args.indexOf("-f")
        assertTrue(fIdx >= 0)
        assertTrue(args[fIdx + 1].contains("[height<=1080]"))
        assertEquals("https://www.youtube.com/watch?v=test123", args.last())
    }

    @Test
    fun buildCliArgs_audioMp3192k() {
        val req = LinkedMediaDownloadRequest(
            url = "https://soundcloud.com/artist/track",
            mediaType = LinkedMediaType.AUDIO,
            audioFormat = LinkedAudioFormat.MP3,
            audioQuality = LinkedAudioQuality.K192,
        )
        val args = LinkedMediaCommandBuilder.buildCliArgs(
            request = req,
            outputTemplate = "/tmp/%(title)s.%(ext)s",
        )
        assertTrue(args.contains("-x"))
        assertTrue(args.contains("--audio-format"))
        assertTrue(args.contains("mp3"))
        assertTrue(args.contains("--audio-quality"))
        assertTrue(args.contains("192K"))
        assertFalse(args.contains("--merge-output-format"))
    }

    @Test
    fun parseYtDlpDumpJson_extractsMetadataAndFiltersStoryboards() {
        val sampleJson = """
            {
              "title": "Nostr Demo Video",
              "uploader": "T-Post Channel",
              "duration": 185,
              "thumbnail": "https://img.example.com/thumb.jpg",
              "extractor_key": "Youtube",
              "webpage_url": "https://www.youtube.com/watch?v=demo",
              "formats": [
                {"format_id": "sb0", "ext": "mhtml", "vcodec": "none", "acodec": "none"},
                {"format_id": "140", "ext": "m4a", "vcodec": "none", "acodec": "mp4a.40.2", "abr": 128, "filesize": 2900000},
                {"format_id": "137", "ext": "mp4", "height": 1080, "fps": 60, "vcodec": "avc1", "acodec": "none", "filesize": 24000000},
                {"format_id": "22", "ext": "mp4", "height": 720, "fps": 30, "vcodec": "avc1", "acodec": "mp4a", "filesize": 12000000}
              ]
            }
        """.trimIndent()
        val info = LinkedMediaCommandBuilder.parseYtDlpDumpJson(sampleJson, "https://youtu.be/demo")
        assertEquals("Nostr Demo Video", info.title)
        assertEquals("T-Post Channel", info.uploader)
        assertEquals("3:05", info.formattedDuration)
        assertEquals("YouTube", info.providerName)
        assertEquals(listOf(1080, 720), info.availableHeights)
        assertEquals(3, info.formats.size)
        assertTrue(info.formats.first().displayLabel.contains("1080p60"))
        assertTrue(info.formats.first().displayLabel.contains("+audio"))
    }

    @Test
    fun sanitizeDisplayFilename_stripsUnsafeCharsAndAppendsExtension() {
        assertEquals(
            "My Video Clip.mp4",
            LinkedMediaCommandBuilder.sanitizeDisplayFilename("My: Video / Clip?", "mp4"),
        )
        assertEquals(
            "track.mp3",
            LinkedMediaCommandBuilder.sanitizeDisplayFilename("track.mp3", "mp3"),
        )
    }
}
