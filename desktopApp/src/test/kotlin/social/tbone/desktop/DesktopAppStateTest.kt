package social.tbone.desktop

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.tbone.bridge.BridgePlatform
import social.tbone.platform.desktop.DesktopPublishReport
import social.tbone.platform.desktop.DesktopScheduledNoteRecord
import social.tbone.platform.desktop.DesktopStoragePaths

class DesktopAppStateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun desktopControllerFullToolboxParityWorksEndToEnd() = runTest {
        val paths = DesktopStoragePaths(
            env = mapOf(
                "XDG_DATA_HOME" to tmp.newFolder("data").path,
                "XDG_CONFIG_HOME" to tmp.newFolder("config").path,
                "XDG_CACHE_HOME" to tmp.newFolder("cache").path,
            ),
            osName = "Linux",
            userHome = tmp.root.path,
        )

        DesktopAppController(
            storagePaths = paths,
            passphraseProvider = { "desktop-test-pass".toCharArray() },
            publishOverride = { ev, relays -> DesktopPublishReport(ev.id, relays.take(1), emptyList(), emptyList()) },
        ).use { ctrl ->
            val engine = ctrl.engine
            assertTrue(engine.generateAccount("DesktopMain").npub.startsWith("npub1"))

            val sha = "f".repeat(64)
            val blob = engine.addBlossomLink("https://cdn.satellite.earth/$sha.png")
            assertNotNull(blob)
            assertEquals(sha, blob!!.sha256)

            val bridge = engine.addBridge("https://bsky.app/profile/alice.bsky.social")
            assertEquals(BridgePlatform.BLUESKY, bridge.platform)
            assertEquals(social.tbone.bridge.BridgeTimestampMode.BRIDGED_TIME, bridge.timestampModeEnum)
            engine.setBridgeTimestampMode(bridge.id, social.tbone.bridge.BridgeTimestampMode.MATCHED_TIME)
            assertEquals(
                social.tbone.bridge.BridgeTimestampMode.MATCHED_TIME,
                ctrl.snapshot().bridges.first { it.id == bridge.id }.timestampModeEnum,
            )

            val folder = engine.createMediaFolder("Inbox")
            engine.moveBlobToFolder(sha, fromFolderId = null, targetFolderId = folder.id)
            assertEquals(folder.id, ctrl.snapshot().mediaBlobs.first { it.sha256 == sha }.folderId)

            val outbox = engine.queueOutboxPost("Queued from desktop")
            val sent = engine.sendOutboxPostNow(outbox.id)
            assertEquals(social.tbone.platform.desktop.DesktopOutboxPost.STATUS_SENT, sent.status)

            val scheduled = engine.composeScheduledNote("Hello from T-Post Desktop #nostr", listOf(blob.url), "test")
            assertTrue(engine.publishScheduledNoteNow(scheduled.id).succeeded)
            assertEquals(DesktopScheduledNoteRecord.STATUS_PUBLISHED, ctrl.snapshot().scheduledNotes.first { it.id == scheduled.id }.status)

            engine.setPin("1337")
            assertTrue(engine.verifyPin("1337"))
            engine.duressWipeAll()
            assertTrue(ctrl.snapshot().accounts.isEmpty())
        }
    }
}
