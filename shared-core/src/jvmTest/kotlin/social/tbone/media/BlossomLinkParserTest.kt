package social.tbone.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlossomLinkParserTest {

    private val sampleHash = "a".repeat(64)

    @Test
    fun parsesStandardBud01BlossomUrl() {
        val parsed = BlossomLinkParser.parse("https://blossom.primal.net/$sampleHash.jpg")
        assertNotNull(parsed)
        parsed!!
        assertEquals("https://blossom.primal.net/$sampleHash.jpg", parsed.url)
        assertEquals("https://blossom.primal.net", parsed.server)
        assertEquals(sampleHash, parsed.sha256)
        assertEquals("jpg", parsed.extension)
        assertEquals("blossom-aaaaaaaaaaaa.jpg", parsed.suggestedName)
        assertEquals("image/jpeg", parsed.guessedMime)
    }

    @Test
    fun normalizesSchemeLessUrlAndAppliesCustomName() {
        val parsed = BlossomLinkParser.parse("nostr.download/$sampleHash.mp4", customName = "demo clip")
        assertNotNull(parsed)
        parsed!!
        assertEquals("https://nostr.download/$sampleHash.mp4", parsed.url)
        assertEquals("https://nostr.download", parsed.server)
        assertEquals("demo clip.mp4", parsed.suggestedName)
        assertEquals("video/mp4", parsed.guessedMime)
    }

    @Test
    fun handlesNonHashUrlWithDeterministicSha256() {
        val parsed = BlossomLinkParser.parse("https://files.example.org/uploads/report.pdf")
        assertNotNull(parsed)
        parsed!!
        assertEquals(64, parsed.sha256.length)
        assertTrue(parsed.sha256.all { it in "0123456789abcdef" })
        assertEquals("report.pdf", parsed.suggestedName)
        assertEquals("pdf", parsed.extension)
    }

    @Test
    fun rejectsInvalidOrNonHttpUrls() {
        assertNull(BlossomLinkParser.parse(""))
        assertNull(BlossomLinkParser.parse("not-a-url"))
        assertNull(BlossomLinkParser.parse("https://blossom.band/"))
        assertNull(BlossomLinkParser.parse("ftp://blossom.band/$sampleHash.png"))
        assertEquals("webp", BlossomLinkParser.extensionFromMime("image/webp; charset=utf-8"))
        assertEquals("mp3", BlossomLinkParser.extensionFromMime("audio/mpeg"))
    }
}
