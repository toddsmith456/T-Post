package social.tbone.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FacebookBridgeBackupCryptoTest {

    private fun samplePayload(): FacebookBridgeBackupPayload = FacebookBridgeBackupPayload(
        exportedAt = 1_795_300_000_000L,
        account = ExportedBridgeAccount(
            pubkey = "a".repeat(64),
            privkeyHex = "1".repeat(64),
            displayName = "NASA",
            pictureUrl = "https://blossom.example/avatar.jpg",
            relays = listOf("wss://relay.damus.io", "wss://nos.lol"),
            relayListConfigured = true,
        ),
        bridge = ExportedBridgeConfig(
            fbUrl = "https://www.facebook.com/NASA",
            fbPageId = "100044561550831",
            fbName = "NASA",
            fbBio = "Explore the universe.",
            fbAvatarUrl = "https://scontent.example.net/avatar.jpg",
            nostrPubkey = "a".repeat(64),
            nostrAvatarUrl = "https://blossom.example/avatar.jpg",
            nostrBannerUrl = "https://blossom.example/banner.jpg",
            syncIntervalMinutes = 60,
            enabled = true,
            includeSourceLink = false,
            bridgePinnedComments = true,
            createdAt = 1_795_200_000_000L,
            lastSyncAt = 1_795_290_000_000L,
            lastStatus = "up to date",
            syncedPostCount = 2,
        ),
        bridgedPosts = listOf(
            ExportedBridgedPost(
                postFingerprint = "fp001",
                fbCreatedAt = 1_795_250_000L,
                nostrEventId = "b".repeat(64),
                textPreview = "Launch update",
                mediaCount = 1,
                syncedAt = 1_795_250_500_000L,
                permalinkUrl = "https://www.facebook.com/NASA/posts/pfbid123",
                pinnedCommentFingerprint = "cfp001",
                pinnedCommentEventId = "c".repeat(64),
            ),
        ),
    )

    @Test
    fun roundTripsEncryptedBridgeBackupWithoutLeakingPlaintext() {
        val original = samplePayload()
        val encrypted = FacebookBridgeBackupCrypto.encrypt(
            payload = original,
            passphrase = "correct-horse-battery-staple",
            iterations = 100_000,
        )
        val rawText = encrypted.toString(Charsets.UTF_8)
        assertTrue(rawText.contains(EncryptedBridgeEnvelope.MAGIC))
        assertFalse("Private key must never appear in plaintext", rawText.contains(original.account.privkeyHex))
        assertFalse("Facebook URL must never appear in plaintext", rawText.contains(original.bridge.fbUrl))

        val restored = FacebookBridgeBackupCrypto.decrypt(encrypted, "correct-horse-battery-staple")
        assertEquals(original, restored)
    }

    @Test
    fun rejectsWrongPassphrase() {
        val encrypted = FacebookBridgeBackupCrypto.encrypt(
            payload = samplePayload(),
            passphrase = "my-secret-passphrase",
            iterations = 100_000,
        )
        try {
            FacebookBridgeBackupCrypto.decrypt(encrypted, "wrong-passphrase")
            fail("Expected decryption to fail with wrong passphrase")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("Wrong passphrase", ignoreCase = true))
        }
    }

    @Test
    fun rejectsTamperedCiphertext() {
        val encrypted = FacebookBridgeBackupCrypto.encrypt(
            payload = samplePayload(),
            passphrase = "my-secret-passphrase",
            iterations = 100_000,
        )
        val text = encrypted.toString(Charsets.UTF_8)
        val marker = "\"ciphertext\":\""
        val idx = text.indexOf(marker) + marker.length
        val flippedChar = if (text[idx] == 'A') 'B' else 'A'
        val tampered = (text.substring(0, idx) + flippedChar + text.substring(idx + 1))
            .toByteArray(Charsets.UTF_8)

        try {
            FacebookBridgeBackupCrypto.decrypt(tampered, "my-secret-passphrase")
            fail("Expected tampered ciphertext to fail AEAD verification")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("Wrong passphrase", ignoreCase = true) ||
                e.message.orEmpty().contains("corrupted", ignoreCase = true))
        }
    }

    @Test
    fun enforcesMinimumPassphraseLengthAndBuildsSafeFilename() {
        try {
            FacebookBridgeBackupCrypto.encrypt(samplePayload(), "short")
            fail("Expected short passphrase rejection")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("at least 8"))
        }

        assertEquals("tpost-bridge-nasa-official.tpost-bridge", FacebookBridgeBackupCrypto.suggestedFileName("NASA Official!!"))
    }
}
