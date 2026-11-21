package social.tbone.bridge

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.tbone.nostr.EventKind

class FacebookBridgeNoteBuilderTest {

    private val dummyPubkey = "0".repeat(64)

    @Test
    fun buildsKind1WithBlossomImagesImetaAndHashtags() {
        val post = FacebookPostData(
            fingerprint = "abc123",
            createdAtSec = 1_795_000_000L,
            text = "Launching into #Space with #NASA!",
            permalinkUrl = "https://www.facebook.com/NASA/posts/1",
            imageUrls = listOf("https://scontent.example.net/orig.jpg"),
        )
        val media = listOf(
            UploadedBridgeMedia(
                url = "https://blossom.example/deadbeef.jpg",
                mime = "image/jpeg",
                sha256 = "deadbeef",
                sizeBytes = 12345L,
                width = 1200,
                height = 800,
            ),
        )

        val note = FacebookBridgeNoteBuilder.buildNote(
            pubkey = dummyPubkey,
            post = post,
            uploadedMedia = media,
            includeSourceLink = false,
            nowSec = 1_795_000_600L,
        )

        assertEquals(EventKind.TEXT_NOTE, note.kind)
        assertEquals(1_795_000_000L, note.createdAt)
        assertTrue(note.content.contains("Launching into #Space with #NASA!"))
        assertTrue(note.content.contains("https://blossom.example/deadbeef.jpg"))
        assertFalse(note.content.contains("facebook.com"))

        val imeta = note.tags.firstOrNull { it[0].jsonPrimitive.content == "imeta" }
        assertTrue(imeta != null)
        val imetaValues = imeta!!.map { it.jsonPrimitive.content }
        assertTrue("url https://blossom.example/deadbeef.jpg" in imetaValues)
        assertTrue("m image/jpeg" in imetaValues)
        assertTrue("x deadbeef" in imetaValues)
        assertTrue("dim 1200x800" in imetaValues)

        val hashtags = note.tags
            .filter { it[0].jsonPrimitive.content == "t" }
            .map { it[1].jsonPrimitive.content }
        assertEquals(listOf("space", "nasa"), hashtags)
    }

    @Test
    fun includesSharedAttributionAndOptionalSourceLinkAndClampsOldTimestamp() {
        val post = FacebookPostData(
            fingerprint = "def456",
            createdAtSec = 1_700_000_000L, // old post (>24h ago)
            text = "",
            sharedAuthor = "NASA Solar System",
            sharedText = "Send your name to Titan!",
            permalinkUrl = "https://www.facebook.com/NASA",
        )
        val now = 1_795_200_000L

        val note = FacebookBridgeNoteBuilder.buildNote(
            pubkey = dummyPubkey,
            post = post,
            uploadedMedia = emptyList(),
            includeSourceLink = true,
            nowSec = now,
        )

        assertEquals(now, note.createdAt)
        assertTrue(note.content.contains("Shared from NASA Solar System:\nSend your name to Titan!"))
        assertTrue(note.content.contains("https://www.facebook.com/NASA"))
    }
}
