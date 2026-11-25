package social.tbone.platform.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

/**
 * The 0.8.2 security bundle, pinned by tests.
 *
 * Before 0.8.2 the vault passphrase was the literal `"tpost-desktop-local"`, which
 * is in this repository. These tests assert that (a) real key material is used,
 * (b) an existing vault written with the public literal is re-encrypted exactly
 * once, and (c) an unreadable vault fails closed instead of being overwritten.
 */
class DesktopVaultSecurityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val legacy = DesktopVaultPassphrase.LEGACY_COMPROMISED_PASSPHRASE

    @Test
    fun legacyLiteralIsNotNullAndNotUsedAsADefault() {
        // Guard rail: if someone reintroduces the literal as a default, this fails.
        assertTrue(legacy.isNotBlank())
        val dir = tmp.newFolder("data")
        val generated = DesktopVaultPassphrase.resolve(dir)
        assertNotEquals(legacy, generated)
        assertTrue("machine key should be hex, got '$generated'", generated.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun machineKeyIsStableAndWrittenOwnerOnly() {
        val dir = tmp.newFolder("data")
        val first = DesktopVaultPassphrase.readOrCreateMachineKey(dir)
        val second = DesktopVaultPassphrase.readOrCreateMachineKey(dir)
        assertEquals(first, second)

        val keyFile = File(dir, DesktopVaultPassphrase.KEY_FILE_NAME)
        assertTrue(keyFile.isFile)
        assertEquals(32 * 2, keyFile.readText().trim().length)

        val perms = runCatching { Files.getPosixFilePermissions(keyFile.toPath()) }.getOrNull()
        if (perms != null) {
            assertFalse("vault.key must not be group/world readable", perms.contains(PosixFilePermission.GROUP_READ))
            assertFalse("vault.key must not be group/world readable", perms.contains(PosixFilePermission.OTHERS_READ))
        }
    }

    @Test
    fun twoInstallsGetDifferentKeys() {
        val a = DesktopVaultPassphrase.readOrCreateMachineKey(tmp.newFolder("a"))
        val b = DesktopVaultPassphrase.readOrCreateMachineKey(tmp.newFolder("b"))
        assertNotEquals(a, b)
    }

    @Test
    fun newVaultRoundTripsWithRealKeyMaterial() {
        val dir = tmp.newFolder("data")
        val vaultFile = File(dir, "vault.enc")
        val pass = DesktopVaultPassphrase.resolve(dir).toCharArray()

        val writer = DesktopKeyVault(vaultFile, { pass.copyOf() })
        writer.putPrivateKey(PUBKEY, PRIVKEY)

        val reader = DesktopKeyVault(vaultFile, { pass.copyOf() })
        assertEquals(PRIVKEY, reader.getPrivateKey(PUBKEY))
        // Nothing to migrate for a vault written with the current key.
        assertFalse(reader.migrateIfNeeded())
    }

    @Test
    fun vaultWrittenWithThePublicLiteralIsReEncryptedOnce() {
        val dir = tmp.newFolder("data")
        val vaultFile = File(dir, "vault.enc")

        // Simulate a vault written by <= 0.8.1.
        DesktopKeyVault(vaultFile, { legacy.toCharArray() }).putPrivateKey(PUBKEY, PRIVKEY)

        // The fixed engine: real key material, with the legacy literal available
        // only for one-time migration.
        val realPass = DesktopVaultPassphrase.resolve(dir)
        val migrated = DesktopKeyVault(
            vaultFile = vaultFile,
            passphraseProvider = { realPass.toCharArray() },
            legacyPassphraseProvider = { legacy.toCharArray() },
        )

        assertTrue("a legacy vault must be detected", migrated.migrateIfNeeded())
        assertEquals("the key must survive migration", PRIVKEY, migrated.getPrivateKey(PUBKEY))
        // Idempotent: a second call has nothing to do.
        assertFalse(migrated.migrateIfNeeded())

        // And the legacy literal must no longer open it.
        val stillLegacyOpen = runCatching {
            DesktopKeyVault(vaultFile, { legacy.toCharArray() }).listPubkeys()
        }
        assertTrue("legacy passphrase must be dead after migration", stillLegacyOpen.isFailure)
    }

    @Test
    fun unreadableVaultFailsClosedInsteadOfReturningEmpty() {
        val dir = tmp.newFolder("data")
        val vaultFile = File(dir, "vault.enc")
        DesktopKeyVault(vaultFile, { "some-other-passphrase".toCharArray() }).putPrivateKey(PUBKEY, PRIVKEY)

        val engine = DesktopKeyVault(
            vaultFile = vaultFile,
            passphraseProvider = { DesktopVaultPassphrase.resolve(dir).toCharArray() },
            legacyPassphraseProvider = { legacy.toCharArray() },
        )
        val failure = runCatching { engine.migrateIfNeeded() }
        assertTrue("must throw rather than silently start empty", failure.isFailure)
    }

    private companion object {
        const val PUBKEY = "1111111111111111111111111111111111111111111111111111111111111111"
        const val PRIVKEY = "2222222222222222222222222222222222222222222222222222222222222222"
    }
}
