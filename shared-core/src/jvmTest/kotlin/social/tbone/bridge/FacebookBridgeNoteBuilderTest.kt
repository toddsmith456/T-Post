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

    @Test
    fun buildsNip10PinnedCommentReplyWithRootTagAndUnwrappedLink() {
        val parentEventId = "a".repeat(64)
        val comment = FacebookPinnedCommentData(
            fingerprint = "cmt1",
            commentId = "222",
            createdAtSec = 1_795_000_030L,
            text = "Read the full story here #Breaking",
            extractedUrls = listOf("https://example.com/full-story"),
            isExplicitlyPinned = true,
        )
        val replyMedia = listOf(
            UploadedBridgeMedia(
                url = "https://blossom.example/cmt.jpg",
                mime = "image/jpeg",
                sha256 = "cafebabe",
                sizeBytes = 4096L,
                width = 640,
                height = 480,
            ),
        )

        val reply = FacebookBridgeNoteBuilder.buildPinnedCommentReply(
            pubkey = dummyPubkey,
            parentEventId = parentEventId,
            parentCreatedAtSec = 1_795_000_000L,
            comment = comment,
            uploadedMedia = replyMedia,
            relayHint = "wss://relay.damus.io",
            nowSec = 1_795_000_600L,
        )

        assertEquals(EventKind.TEXT_NOTE, reply.kind)
        assertEquals(1_795_000_030L, reply.createdAt)
        assertTrue(reply.content.contains("Read the full story here #Breaking"))
        assertTrue(reply.content.contains("https://example.com/full-story"))
        assertTrue(reply.content.contains("https://blossom.example/cmt.jpg"))

        val eTag = reply.tags.first { it[0].jsonPrimitive.content == "e" }.map { it.jsonPrimitive.content }
        assertEquals(listOf("e", parentEventId, "wss://relay.damus.io", "root"), eTag)

        val pTag = reply.tags.first { it[0].jsonPrimitive.content == "p" }.map { it.jsonPrimitive.content }
        assertEquals(listOf("p", dummyPubkey), pTag)

        val imeta = reply.tags.first { it[0].jsonPrimitive.content == "imeta" }.map { it.jsonPrimitive.content }
        assertTrue("url https://blossom.example/cmt.jpg" in imeta)

        val hashtags = reply.tags
            .filter { it[0].jsonPrimitive.content == "t" }
            .map { it[1].jsonPrimitive.content }
        assertEquals(listOf("breaking"), hashtags)
    }
}
