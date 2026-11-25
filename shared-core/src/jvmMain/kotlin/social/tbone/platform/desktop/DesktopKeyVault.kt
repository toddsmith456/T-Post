package social.tbone.platform.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import social.tbone.platform.PlatformKeyVault
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted file-backed [PlatformKeyVault] for Desktop Linux, Alpine Linux (musl),
 * macOS, and Windows. Uses PBKDF2WithHmacSHA256 (120,000 iterations) + AES-256-GCM
 * with atomic replacement and 0600 POSIX permissions. Zero native JNI/glibc.
 */
class DesktopKeyVault(
    private val vaultFile: File,
    private val passphraseProvider: () -> CharArray,
    /**
     * Passphrase used by vaults written before 0.8.2, when the engine defaulted to
     * a literal in the source. Supplied only so [migrateIfNeeded] can open such a
     * vault once and re-encrypt it with the real key. Never used for new writes.
     */
    private val legacyPassphraseProvider: (() -> CharArray)? = null,
) : PlatformKeyVault {

    @Serializable
    private data class VaultEnvelope(
        val version: Int = 1,
        val iterations: Int = KDF_ITERATIONS,
        val saltBase64: String,
        val ivBase64: String,
        val ciphertextBase64: String,
    )

    @Serializable
    private data class VaultPayload(
        val keys: Map<String, String> = emptyMap(),
    )

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val rng = SecureRandom()

    override fun putPrivateKey(pubkeyHex: String, privkeyHex: String) {
        val pub = normalizeHex64(pubkeyHex, "pubkeyHex")
        val priv = normalizeHex64(privkeyHex, "privkeyHex")
        synchronized(lock) {
            val current = readPayloadLocked().keys.toMutableMap()
            current[pub] = priv
            writePayloadLocked(VaultPayload(current))
        }
    }

    override fun getPrivateKey(pubkeyHex: String): String? {
        val pub = pubkeyHex.trim().lowercase()
        synchronized(lock) {
            return readPayloadLocked().keys[pub]
        }
    }

    override fun removePrivateKey(pubkeyHex: String) {
        val pub = pubkeyHex.trim().lowercase()
        synchronized(lock) {
            val current = readPayloadLocked().keys.toMutableMap()
            if (current.remove(pub) != null) {
                writePayloadLocked(VaultPayload(current))
            }
        }
    }

    override fun listPubkeys(): Set<String> = synchronized(lock) {
        readPayloadLocked().keys.keys.toSet()
    }

    override fun wipeAll() {
        synchronized(lock) {
            if (vaultFile.exists()) {
                runCatching {
                    val len = vaultFile.length().coerceIn(0L, 1_048_576L).toInt()
                    if (len > 0) {
                        val noise = ByteArray(len).also { rng.nextBytes(it) }
                        vaultFile.writeBytes(noise)
                    }
                }
                vaultFile.delete()
            }
        }
    }

    /**
     * Re-encrypts a vault that was written with the pre-0.8.2 hardcoded
     * passphrase, using the real key from [passphraseProvider].
     *
     * Returns `true` when a migration happened, `false` when there was nothing to
     * do (no vault yet, or it already opens with the current passphrase). Throws
     * [IllegalStateException] when the vault cannot be opened with either
     * passphrase — that means the key material is gone, and pretending otherwise
     * would silently replace the user's keys with an empty vault.
     */
    fun migrateIfNeeded(): Boolean = synchronized(lock) {
        if (!vaultFile.exists() || vaultFile.length() == 0L) return false

        val opensWithCurrent = runCatching { readPayloadLocked() }.isSuccess
        if (opensWithCurrent) return false

        val legacy = legacyPassphraseProvider
            ?: throw IllegalStateException(
                "vault.enc cannot be decrypted with the configured passphrase. " +
                    "Restore the key material (${DesktopVaultPassphrase.KEY_FILE_NAME} or $ENV_VAR_FOR_MESSAGES) " +
                    "or remove the vault to start over.",
            )

        val recovered = runCatching { readPayloadLocked(legacy) }.getOrElse {
            throw IllegalStateException(
                "vault.enc cannot be decrypted with the configured passphrase or the " +
                    "legacy 0.8.x default. The key material is missing.",
                it,
            )
        }
        // Rewrite with the current (non-public) passphrase.
        writePayloadLocked(recovered)
        true
    }

    private fun readPayloadLocked(passphrase: () -> CharArray = passphraseProvider): VaultPayload {
        if (!vaultFile.exists() || vaultFile.length() == 0L) return VaultPayload()
        val env = json.decodeFromString(VaultEnvelope.serializer(), vaultFile.readText(Charsets.UTF_8))
        val salt = Base64.getDecoder().decode(env.saltBase64)
        val iv = Base64.getDecoder().decode(env.ivBase64)
        val ciphertext = Base64.getDecoder().decode(env.ciphertextBase64)
        val pass = passphrase()
        val key = deriveKey(pass, salt, env.iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(ciphertext)
            try {
                json.decodeFromString(VaultPayload.serializer(), plaintext.toString(Charsets.UTF_8))
            } finally {
                plaintext.fill(0)
            }
        } finally {
            pass.fill('\u0000')
            key.fill(0)
        }
    }

    private fun writePayloadLocked(payload: VaultPayload) {
        val parent = vaultFile.parentFile ?: File(".")
        if (!parent.exists()) parent.mkdirs()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val pass = passphraseProvider()
        val key = deriveKey(pass, salt, KDF_ITERATIONS)
        val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val ct = cipher.doFinal(plaintext)
            val env = VaultEnvelope(
                saltBase64 = Base64.getEncoder().encodeToString(salt),
                ivBase64 = Base64.getEncoder().encodeToString(iv),
                ciphertextBase64 = Base64.getEncoder().encodeToString(ct),
            )
            val tmp = File(parent, "${vaultFile.name}.tmp")
            tmp.writeText(json.encodeToString(env), Charsets.UTF_8)
            runCatching {
                Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------"))
            }
            Files.move(tmp.toPath(), vaultFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            pass.fill('\u0000')
            key.fill(0)
            plaintext.fill(0)
        }
    }

    private fun deriveKey(pass: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pass, salt, iterations, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun normalizeHex64(input: String, label: String): String {
        val clean = input.trim().lowercase()
        require(clean.length == 64 && clean.all { it in "0123456789abcdef" }) {
            "$label must be 64 lowercase hex characters"
        }
        return clean
    }

    companion object {
        private const val KDF_ITERATIONS = 120_000
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12
        private const val KEY_BITS = 256
        private const val GCM_TAG_BITS = 128

        /** Referenced in error text so operators know which knob to look for. */
        private const val ENV_VAR_FOR_MESSAGES = DesktopVaultPassphrase.ENV_VAR
    }
}
