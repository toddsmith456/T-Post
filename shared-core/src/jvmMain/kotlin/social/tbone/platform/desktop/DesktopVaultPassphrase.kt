package social.tbone.platform.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom

/**
 * Resolves the passphrase that encrypts `vault.enc` on Desktop and Alpine.
 *
 * ## Why this exists
 *
 * Until 0.8.2 the engine handed [DesktopKeyVault] a **hardcoded** default:
 *
 * ```kotlin
 * passphraseProvider: () -> CharArray = {
 *     (System.getenv("TPOST_VAULT_PASSPHRASE") ?: "tpost-desktop-local").toCharArray()
 * }
 * ```
 *
 * The vault itself is sound — PBKDF2-HMAC-SHA256 at 120 000 iterations, AES-256-GCM,
 * a fresh salt and IV per write, atomic replacement, `0600` permissions — but the
 * key was a literal string in a public repository. Anyone who could read
 * `vault.enc` (a backup, a sync folder, another local user, a container layer,
 * malware with read access) could decrypt every `nsec` stored in it. The app
 * *looked* encrypted, which is the dangerous part.
 *
 * ## Order of preference
 *
 * 1. **`TPOST_VAULT_PASSPHRASE`** — an explicit passphrase the operator chose.
 *    Best option: the secret lives outside the data directory, so a stolen
 *    `vault.enc` alone is useless.
 * 2. **`<dataDir>/vault.key`** — 32 random bytes generated on first run, hex,
 *    `0600`. Zero-friction fallback for the headless daemon and the GUI, and it
 *    removes the "constant in the source" defect. It is **not** equivalent to
 *    option 1: key and ciphertext share a directory, so it only defends against
 *    someone who obtains one without the other (a vault-only backup, a careless
 *    `cp vault.enc`, a support bundle).
 * 3. Nothing. Refuse, rather than silently degrade.
 *
 * The old literal is kept **only** as [LEGACY_COMPROMISED_PASSPHRASE], so an
 * existing vault can be detected and re-encrypted once (see
 * `DesktopKeyVault.migrateIfNeeded`).
 */
object DesktopVaultPassphrase {

    /** Environment variable honoured before the on-disk key. */
    const val ENV_VAR = "TPOST_VAULT_PASSPHRASE"

    /** File name of the per-install random key inside the data directory. */
    const val KEY_FILE_NAME = "vault.key"

    /**
     * The passphrase shipped in every 0.8.x build before 0.8.2. Public, therefore
     * worthless — retained solely to detect and migrate vaults that used it.
     */
    const val LEGACY_COMPROMISED_PASSPHRASE = "tpost-desktop-local"

    private const val KEY_BYTES = 32

    /**
     * Builds the provider handed to [DesktopKeyVault].
     *
     * @param dataDir directory holding `vault.enc`; the generated key is written
     *   alongside it as `vault.key` with `0600` permissions.
     */
    fun provider(dataDir: File): () -> CharArray = {
        resolve(dataDir).toCharArray()
    }

    /** Resolves the passphrase for [dataDir], creating the machine key if needed. */
    fun resolve(dataDir: File): String {
        System.getenv(ENV_VAR)?.takeIf { it.isNotBlank() }?.let { return it }
        return readOrCreateMachineKey(dataDir)
    }

    /** True when the operator supplied their own passphrase. */
    fun usesExplicitPassphrase(): Boolean =
        !System.getenv(ENV_VAR).isNullOrBlank()

    /**
     * Reads `<dataDir>/vault.key`, generating it on first run.
     *
     * Written with `CREATE_NEW` semantics so two processes racing on a fresh
     * install cannot end up with different keys: the loser re-reads the winner's.
     */
    fun readOrCreateMachineKey(dataDir: File): String {
        val keyFile = File(dataDir, KEY_FILE_NAME)
        keyFile.parentFile?.let { if (!it.exists()) it.mkdirs() }

        if (keyFile.isFile) {
            val existing = runCatching { keyFile.readText(Charsets.UTF_8).trim() }.getOrNull()
            if (!existing.isNullOrBlank() && existing.length >= 32) return existing
        }

        val rng = SecureRandom()
        val hex = ByteArray(KEY_BYTES)
            .also { rng.nextBytes(it) }
            .joinToString("") { "%02x".format(it) }

        val created = runCatching {
            // Atomic create: another process may have won the race.
            Files.write(
                keyFile.toPath(),
                hex.toByteArray(Charsets.UTF_8),
                java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE,
            )
            runCatching {
                Files.setPosixFilePermissions(
                    keyFile.toPath(),
                    PosixFilePermissions.fromString("rw-------"),
                )
            }
            true
        }.getOrDefault(false)

        if (created) return hex

        // Lost the race (or a filesystem without POSIX perms): use whatever landed.
        val winner = runCatching { keyFile.readText(Charsets.UTF_8).trim() }.getOrNull()
        require(!winner.isNullOrBlank()) {
            "could not create or read $KEY_FILE_NAME in ${dataDir.absolutePath}"
        }
        return winner
    }
}
