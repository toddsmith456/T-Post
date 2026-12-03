package social.tbone.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-trip tests for the Harbor (Polycentric Protocol v2) read path:
 * messages are *encoded* with the same hand-written codec the parser uses and
 * then decoded, against fixtures that mirror the field numbers in
 * futo-org/Harbor `protos/polycentric/v2`.
 */
class HarborBridgeParserTest {

    private val identity = "ab".repeat(32) // 64 hex chars
    private val signingKey = ByteArray(32) { (it + 1).toByte() }
    private val imageDigest = ByteArray(32) { 0xde.toByte() }
    private val serverUrl = "https://harbor.example.com"
    private val cdnUrl = "https://cdn.harbor.example.com"

    // ── fixtures built with the codec itself ────────────────────────────────

    private fun eventBytes(sequence: Long, createdAtMillis: Long): ByteArray =
        HarborProto.writer {
            writeMessage(1) { // Event.key
                writeInt32(1, 2) // collection = Feed
                writeString(2, identity)
                writeMessage(3) { // signed_by PublicKey
                    writeInt32(1, 1) // ED25519
                    writeBytes(2, signingKey)
                }
                writeUInt64(4, sequence)
            }
            writeUInt64(7, createdAtMillis) // created_at (ms)
            writeString(99, "future-protocol-field") // unknown fields must be skipped
        }

    /** One serialized `ImageSet` holding two `Image` variants: 800×600 and 100×100. */
    private fun imageSetBytes(): ByteArray = HarborProto.writer {
        writeMessage(1) { // ImageSet.images — the large variant
            writeMessage(1) { // Image.blob
                writeMessage(1) { // ContentDigest
                    writeInt32(1, 1) // SHA256
                    writeBytes(2, imageDigest)
                }
                writeString(2, "image/jpeg")
            }
            writeInt32(2, 800) // width
            writeInt32(3, 600) // height
        }
        writeMessage(1) { // ImageSet.images — the small variant (same digest)
            writeMessage(1) { // Image.blob
                writeMessage(1) { // ContentDigest
                    writeInt32(1, 1)
                    writeBytes(2, imageDigest)
                }
            }
            writeInt32(2, 100)
            writeInt32(3, 100)
        }
    }

    /** One EventBundle wrapping a pre-serialized Content message. */
    private fun bundleWithContent(
        contentBytes: ByteArray,
        sequence: Long = 7L,
        createdAtMillis: Long = 1_795_000_123_000L,
    ): ByteArray = HarborProto.writer {
        writeMessage(1) { // SignedEvent
            writeBytes(1, ByteArray(64) { 7 }) // signature (not parsed)
            writeBytes(2, eventBytes(sequence, createdAtMillis))
        }
        writeMessage(2) { // SerializedContent
            writeBytes(1, contentBytes)
        }
    }

    private fun postContentBytes(
        text: String,
        withImages: Boolean = false,
        withLink: Boolean = false,
        withReply: Boolean = false,
    ): ByteArray = HarborProto.writer {
        writeMessage(2) { // Content.post
            writeString(1, text)
            if (withReply) {
                writeMessage(2) { // PostReply { root = EventKey }
                    writeMessage(1) {
                        writeInt32(1, 2)
                        writeString(2, identity)
                        writeUInt64(4, 3)
                    }
                }
            }
            if (withImages) {
                writeBytes(3, imageSetBytes()) // Post.images: repeated ImageSet
            }
            if (withLink) {
                writeMessage(5) { // Link
                    writeString(1, "Example title")
                    writeString(4, "https://example.com/story")
                }
            }
        }
    }

    // ── tests ───────────────────────────────────────────────────────────────

    @Test
    fun decodesFeedPostsTextImagesLinksAndTimestamps() {
        val content = postContentBytes(
            text = "hello from harbor #nostr",
            withImages = true,
            withLink = true,
        )
        val response = HarborProto.writer { writeMessage(1, bundleWithContent(content)) }

        val posts = HarborBridgeParser.decodeFeedResponse(response, serverUrl, cdnUrl)
        assertEquals(1, posts.size)
        val post = posts[0]
        assertEquals(identity, post.identity)
        assertEquals(signingKey.toHex(), post.signerHex)
        assertEquals(7L, post.sequence)
        assertEquals(1_795_000_123L, post.createdAtSec) // ms → s
        assertEquals("hello from harbor #nostr", post.text)
        assertFalse(post.isReply)
        assertEquals("Example title", post.linkTitle)
        assertEquals("https://example.com/story", post.linkUrl)
        // Largest variant of the ImageSet wins, resolved against the CDN base.
        assertEquals(1, post.imageUrls.size)
        assertEquals("$cdnUrl/blob/${imageDigest.toHex()}", post.imageUrls[0])

        val mapped = HarborBridgeParser.toBridgePosts(posts).single()
        assertEquals("hello from harbor #nostr", mapped.text)
        assertEquals(1_795_000_123L, mapped.createdAtSec)
        assertEquals("example.com", mapped.linkDomain)
        assertTrue(mapped.fingerprint.startsWith("harbor-abababab"))
        assertTrue(mapped.fingerprint.endsWith("-7"))
        assertTrue(mapped.hasPublishableContent)
    }

    @Test
    fun decodesFeedWithoutCdnFallsBackToServerBaseUrl() {
        val content = HarborProto.writer {
            writeMessage(2) { // Content.post
                writeString(1, "pic post")
                writeBytes(3, imageSetBytes())
            }
        }
        val response = HarborProto.writer {
            writeMessage(1, bundleWithContent(content))
        }

        val posts = HarborBridgeParser.decodeFeedResponse(response, serverUrl, null)
        assertEquals(1, posts.size)
        assertEquals("$serverUrl/blob/${imageDigest.toHex()}", posts[0].imageUrls[0])
    }

    @Test
    fun marksRepliesAndSkipsNonPostContent() {
        val replyContent = postContentBytes(text = "a reply", withReply = true)
        val reactionContent = HarborProto.writer {
            writeMessage(6) { // Content.reaction — not a post; must be skipped
                writeMessage(1) { // EventKey
                    writeInt32(1, 2)
                    writeString(2, identity)
                    writeUInt64(4, 5)
                }
                writeString(2, "🔥")
            }
        }
        val response = HarborProto.writer {
            // Reaction first — the reply must still decode cleanly after a skip.
            writeMessage(1, bundleWithContent(reactionContent, sequence = 9L))
            writeMessage(1, bundleWithContent(replyContent, sequence = 8L))
        }

        val posts = HarborBridgeParser.decodeFeedResponse(response, serverUrl, null)
        assertEquals(1, posts.size)
        assertTrue(posts[0].isReply)
        assertEquals("a reply", posts[0].text)
    }

    @Test
    fun skipsBundlesWithoutContent() {
        // SignedEvent present but no SerializedContent → dropped, no crash.
        val broken = HarborProto.writer {
            writeMessage(1) {
                writeMessage(1) { writeBytes(2, eventBytes(1L, 1_700_000_000_000L)) }
            }
        }
        val response = HarborProto.writer { writeMessage(1, broken) }
        assertTrue(HarborBridgeParser.decodeFeedResponse(response, serverUrl, null).isEmpty())
    }

    @Test
    fun toBridgePostsFiltersUnpublishableAndKeepsTimelessPostsAtZero() {
        val withText = HarborBridgeParser.HarborFeedPost(
            identity = identity, signerHex = "cd", sequence = 1L,
            createdAtSec = 0L, text = "hi", imageUrls = emptyList(),
            linkTitle = null, linkUrl = null, isReply = false,
        )
        val empty = HarborBridgeParser.HarborFeedPost(
            identity = identity, signerHex = "cd", sequence = 2L,
            createdAtSec = 1_700_000_000L, text = "   ", imageUrls = emptyList(),
            linkTitle = null, linkUrl = null, isReply = false,
        )
        val mapped = HarborBridgeParser.toBridgePosts(listOf(withText, empty))
        // Blank text with no media/link is not publishable; a timeless post still is.
        assertEquals(1, mapped.size)
        assertEquals(0L, mapped[0].createdAtSec)
    }

    @Test
    fun decodesProfileUpdates() {
        val profileContent = HarborProto.writer {
            writeMessage(7) { // Content.profile_update
                writeString(1, "Harbor Tester")
                writeBytes(2, imageSetBytes()) // avatar ImageSet
                writeString(4, "Bridging one server to many.")
            }
        }
        val response = HarborProto.writer {
            writeMessage(1, bundleWithContent(profileContent))
        }

        val profile = HarborBridgeParser.decodeProfileResponse(response, serverUrl, cdnUrl)
        assertEquals("Harbor Tester", profile?.name)
        assertEquals("Bridging one server to many.", profile?.description)
        assertEquals("$cdnUrl/blob/${imageDigest.toHex()}", profile?.avatarUrl)
        assertNull(profile?.bannerUrl)
    }

    @Test
    fun decodesServerInfoCdnUrl() {
        // ServerInfo { ServerVersion version = 1; string cdn_url = 2; }
        val serverInfo = HarborProto.writer {
            writeMessage(1) { writeString(1, "0.4.0") } // version
            writeString(2, cdnUrl)
        }
        // GetServerInfoResponse { ServerInfo server_info = 1; }
        val response = HarborProto.writer { writeMessage(1, serverInfo) }
        assertEquals(cdnUrl, HarborBridgeParser.decodeServerInfoCdnUrl(response))
        assertNull(HarborBridgeParser.decodeServerInfoCdnUrl(HarborProto.writer { }))
    }

    @Test
    fun blobUrlPrefersCdnThenServerAndNeedsDigest() {
        assertEquals(
            "$cdnUrl/blob/de",
            HarborBridgeParser.blobUrl(serverUrl, cdnUrl, byteArrayOf(0xde.toByte())),
        )
        assertEquals(
            "$serverUrl/blob/de",
            HarborBridgeParser.blobUrl("$serverUrl/", null, byteArrayOf(0xde.toByte())),
        )
        assertNull(HarborBridgeParser.blobUrl(serverUrl, cdnUrl, null))
        assertNull(HarborBridgeParser.blobUrl(serverUrl, "", ByteArray(0)))
    }

    @Test
    fun encodesRequestsRoundTrip() {
        val feedRequest = HarborBridgeParser.encodeGetIdentityFeedRequest(identity, 25)
        val r = HarborProto.Reader(feedRequest)
        var seenIdentity = ""
        var seenLimit = 0
        while (true) {
            val (field, wire) = r.nextField() ?: break
            when {
                field == 1 && wire == HarborProto.WIRE_LEN -> seenIdentity = r.readString()
                field == 2 && wire == HarborProto.WIRE_LEN -> {
                    val page = HarborProto.Reader(r.readBytes())
                    while (true) {
                        val (pf, pw) = page.nextField() ?: break
                        if (pf == 1 && pw == HarborProto.WIRE_VARINT) seenLimit = page.readInt32()
                        else page.skip(pw)
                    }
                }
                else -> r.skip(wire)
            }
        }
        assertEquals(identity, seenIdentity)
        assertEquals(25, seenLimit)

        val profileRequest = HarborBridgeParser.encodeGetProfileRequest(identity)
        val pr = HarborProto.Reader(profileRequest)
        val (pf, pw) = pr.nextField() ?: error("empty profile request")
        assertEquals(1, pf)
        assertEquals(HarborProto.WIRE_LEN, pw)
        assertEquals(identity, pr.readString())

        // Empty request encodes to zero bytes.
        assertEquals(0, HarborBridgeParser.encodeGetServerInfoRequest().size)
    }

    @Test
    fun codecHandlesVarintEdgesAndOmitsProto3Defaults() {
        val bytes = HarborProto.writer {
            writeInt32(1, 300)
            writeUInt64(2, Long.MAX_VALUE)
            writeBool(3, true)
            writeBool(4, false) // default → omitted
            writeString(5, "") // default → omitted
            writeInt32(6, 0) // default → omitted
        }
        val r = HarborProto.Reader(bytes)
        val seen = mutableMapOf<Int, Long>()
        while (true) {
            val (field, wire) = r.nextField() ?: break
            when (field) {
                1, 2, 3 -> seen[field] = r.readVarint()
                else -> r.skip(wire)
            }
        }
        assertEquals(300L, seen[1])
        assertEquals(Long.MAX_VALUE, seen[2])
        assertEquals(1L, seen[3])
        assertFalse(seen.containsKey(4))
        assertFalse(seen.containsKey(5))
        assertFalse(seen.containsKey(6))
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }