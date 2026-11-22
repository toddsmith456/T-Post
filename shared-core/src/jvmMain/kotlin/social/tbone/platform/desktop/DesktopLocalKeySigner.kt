package social.tbone.platform.desktop

import social.tbone.account.signer.NostrSigner
import social.tbone.nostr.Crypto
import social.tbone.nostr.Event
import social.tbone.nostr.Nip44
import social.tbone.nostr.UnsignedEvent
import social.tbone.nostr.hexToBytes
import social.tbone.platform.PlatformKeyVault

/**
 * Pure-JVM [NostrSigner] backed by [PlatformKeyVault], using BIP-340 Schnorr
 * signing (`Crypto.signEvent`) and NIP-44 v2 encryption/decryption (`Nip44`).
 */
class DesktopLocalKeySigner(
    override val pubkey: String,
    private val vault: PlatformKeyVault,
) : NostrSigner {

    override suspend fun signEvent(unsigned: UnsignedEvent): Result<Event> = runCatching {
        val privHex = vault.getPrivateKey(pubkey)
            ?: error("No private key found in vault for pubkey $pubkey")
        val privBytes = privHex.hexToBytes()
        try {
            Crypto.signEvent(unsigned.copy(pubkey = pubkey), privBytes)
        } finally {
            privBytes.fill(0)
        }
    }

    override suspend fun nip44Encrypt(plaintext: String, recipientPubkey: String): Result<String> = runCatching {
        val privHex = vault.getPrivateKey(pubkey)
            ?: error("No private key found in vault for pubkey $pubkey")
        val privBytes = privHex.hexToBytes()
        try {
            Nip44.encrypt(plaintext, privBytes, recipientPubkey.hexToBytes())
        } finally {
            privBytes.fill(0)
        }
    }

    override suspend fun nip44Decrypt(ciphertext: String, senderPubkey: String): Result<String> = runCatching {
        val privHex = vault.getPrivateKey(pubkey)
            ?: error("No private key found in vault for pubkey $pubkey")
        val privBytes = privHex.hexToBytes()
        try {
            Nip44.decrypt(ciphertext, privBytes, senderPubkey.hexToBytes())
        } finally {
            privBytes.fill(0)
        }
    }
}
