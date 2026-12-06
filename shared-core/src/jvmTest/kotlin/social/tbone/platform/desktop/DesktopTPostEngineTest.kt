package social.tbone.platform.desktop

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.tbone.bridge.BridgePlatform
import social.tbone.bridge.FacebookPostData
import social.tbone.bridge.FacebookProfileData
import social.tbone.nostr.Event
import social.tbone.nostr.EventKind
import social.tbone.nostr.Nip19
import java.io.File
import java.net.InetSocketAddress

class DesktopTPostEngineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun testPaths() = DesktopStoragePaths(
        env = mapOf(
            "XDG_DATA_HOME" to File(tmp.root, "data").path,
            "XDG_CONFIG_HOME" to File(tmp.root, "config").path,
            "XDG_CACHE_HOME" to File(tmp.root, "cache").path,
        ),
        osName = "Linux",
        userHome = tmp.root.path,
    )

    @Test
    fun accountsImportExportPersistencePinDecoyAndDuressWipe() = runTest {
        val paths = testPaths()
        val generatedNsec: String
        val generatedPub: String

        DesktopTPostEngine(storagePaths = paths, passphraseProvider = { "test-pass-123".toCharArray() }).use { engine ->
            val acct = engine.generateAccount("Primary")
            generatedPub = acct.pubkeyHex
            generatedNsec = engine.exportNsec(acct.pubkeyHex)
            assertTrue(generatedNsec.startsWith("nsec1"))
            assertEquals(acct.npub, Nip19.hexToNpub(acct.pubkeyHex))
            assertEquals(64, engine.runSchnorrSelfCheck(acct.pubkeyHex).getOrThrow().length)
            engine.addRelay("wss://relay.example.org")
            engine.addBlossomServer("https://blossom.example.org")
            engine.setDefaultBlossomServer("https://blossom.example.org")
            engine.setPin("4242")
            assertTrue(engine.verifyPin("4242"))
            assertFalse(engine.verifyPin("9999"))
            engine.upsertDecoyNote(title = "Grocery", body = "Apples")
        }

        DesktopTPostEngine(storagePaths = paths, passphraseProvider = { "test-pass-123".toCharArray() }).use { reopened ->
            val snap = reopened.snapshot()
            assertEquals(generatedPub, snap.activePubkeyHex)
            assertTrue("wss://relay.example.org" in snap.relays)
            assertEquals("https://blossom.example.org", snap.defaultBlossomServer)
            assertTrue(snap.security.pinEnabled)
            assertTrue(reopened.verifyPin("4242"))
            assertTrue(snap.security.decoyNotes.any { it.title == "Grocery" })

            reopened.duressWipeAll()
            assertTrue(reopened.snapshot().accounts.isEmpty())
            val restored = reopened.importPrivateKey(generatedNsec, "Restored")
            assertEquals(generatedPub, restored.pubkeyHex)
        }
    }

    @Test
    fun blossomUploadMirrorListAndDeleteAgainstLocalMockServer() = runTest {
        val uploadedHashes = mutableMapOf<String, ByteArray>()
        var authHeaderSeen: String? = null
        var deleteCalled = false

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"

        server.createContext("/upload") { ex ->
            authHeaderSeen = ex.requestHeaders.getFirst("Authorization")
            val bytes = ex.requestBody.readBytes()
            val sha = ex.requestHeaders.getFirst("X-SHA-256") ?: "0".repeat(64)
            uploadedHashes[sha] = bytes
            val out = """{"url":"$baseUrl/$sha.txt","sha256":"$sha","size":${bytes.size},"type":"text/plain"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.createContext("/mirror") { ex ->
            val sha = uploadedHashes.keys.first()
            val out = """{"url":"$baseUrl/mirrored/$sha.txt","sha256":"$sha","size":11,"type":"text/plain"}""".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.createContext("/list/") { ex ->
            val extraSha = "b".repeat(64)
            val out = """[{"url":"$baseUrl/$extraSha.png","sha256":"$extraSha","size":1024,"type":"image/png"}]""".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.createContext("/") { ex ->
            if (ex.requestMethod.equals("DELETE", ignoreCase = true)) {
                deleteCalled = true
                ex.sendResponseHeaders(200, -1)
                ex.close()
            } else {
                ex.sendResponseHeaders(404, -1)
                ex.close()
            }
        }
        server.start()

        try {
            val publishedEvents = mutableListOf<Event>()
            val publisher = DesktopRelayPublisher(customClientProvider = { OkHttpClient() })
            DesktopTPostEngine(
                storagePaths = testPaths(),
                relayPublisher = publisher,
                passphraseProvider = { "blossom-pass".toCharArray() },
                publishOverride = { ev, relays ->
                    publishedEvents += ev
                    DesktopPublishReport(ev.id, relays.take(1), emptyList(), emptyList())
                },
            ).use { engine ->
                engine.generateAccount("MediaTester")
                engine.store.update { it.copy(blossomServers = listOf(baseUrl), defaultBlossomServer = baseUrl) }

                val sample = File(tmp.root, "hello.txt").apply { writeText("hello tpost") }
                val blob = engine.uploadFileToBlossom(sample)
                assertEquals(64, blob.sha256.length)
                assertTrue(authHeaderSeen?.startsWith("Nostr ") == true)

                val mirrored = engine.mirrorBlob(blob.sha256, baseUrl)
                assertTrue(mirrored.mirrors.any { it.contains("/mirrored/") })

                assertEquals(1, engine.syncBlossomList(baseUrl))
                assertEquals(2, engine.snapshot().mediaBlobs.size)

                assertTrue(engine.publishBlossomServerList().succeeded)
                assertEquals(DesktopTPostEngine.KIND_BLOSSOM_SERVERS, publishedEvents.last().kind)

                assertTrue(engine.deleteBlob(blob.sha256, removeFromServer = true))
                assertTrue(deleteCalled)
                assertEquals(1, engine.snapshot().mediaBlobs.size)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun socialBridgeSyncDedupEncryptedBackupScheduledNotesAndDmsWorkEndToEnd() = runTest {
        val publishedEvents = mutableListOf<Event>()
        val now = 1_760_000_000L

        DesktopTPostEngine(
            storagePaths = testPaths(),
            passphraseProvider = { "tools-pass".toCharArray() },
            publishOverride = { ev, relays ->
                assertTrue(ev.verify())
                publishedEvents += ev
                DesktopPublishReport(ev.id, relays.take(2), emptyList(), emptyList())
            },
            fetchBridgeOverride = { _, canonicalUrl ->
                FacebookProfileData(
                    canonicalUrl = canonicalUrl,
                    name = "Alice Bluesky",
                    bio = "Privacy advocate",
                    posts = listOf(
                        FacebookPostData(fingerprint = "bsky-post-1", createdAtSec = now - 60, text = "Hello from Bluesky #nostr", permalinkUrl = "https://bsky.app/profile/alice.bsky.social/post/1"),
                    ),
                )
            },
        ).use { engine ->
            engine.generateAccount("Main")
            val bridge = engine.addBridge("https://bsky.app/profile/alice.bsky.social")
            assertEquals(BridgePlatform.BLUESKY, bridge.platform)

            assertEquals(1, engine.syncBridgeNow(bridge.id).publishedPosts)
            assertEquals(1, engine.syncBridgeNow(bridge.id).skippedAlreadySynced)

            val backupBytes = engine.exportBridgeBackup(bridge.id, "strong-backup-passphrase")
            engine.removeBridge(bridge.id)
            val restoredBridge = engine.importBridgeBackup(backupBytes, "strong-backup-passphrase")
            assertEquals(bridge.nostrPubkeyHex, restoredBridge.nostrPubkeyHex)
            assertEquals(1, restoredBridge.syncedPostCount)

            val scheduled = engine.composeScheduledNote(
                content = "Favorite Linux distro? #linux",
                mediaUrls = listOf("https://blossom.primal.net/${"c".repeat(64)}.jpg"),
                contentWarning = "distro war",
                extraHashtags = listOf("alpine"),
                pollEnabled = true,
                pollOptions = listOf("Alpine", "Debian", "Fedora"),
                scheduledForSec = now - 5,
            )
            engine.composeScheduledNote(content = "Dead Man's Switch notice", isDms = true)
            engine.armDeadManSwitch(enabled = true, intervalHours = 1, hidden = false, nowSec = now - 7200)

            val due = engine.processDueWork(nowSec = now, syncDueBridges = false)
            assertEquals(1, due.publishedScheduledNotes)
            assertTrue(due.triggeredDms)
            assertEquals(1, due.publishedDmsNotes)

            val pollEv = publishedEvents.firstOrNull { it.kind == EventKind.POLL }
            assertNotNull(pollEv)
            assertTrue(pollEv!!.tags.toString().contains("imeta"))
            assertEquals(DesktopScheduledNoteRecord.STATUS_PUBLISHED, engine.snapshot().scheduledNotes.first { it.id == scheduled.id }.status)
            assertFalse(engine.snapshot().deadManSwitch.enabled)
        }
    }

    @Test
    fun mediaFoldersOutboxAndBridgeTimestampModesWorkEndToEnd() = runTest {
        val publishedEvents = mutableListOf<Event>()
        var failNextOutbox = true
        val now = 1_760_000_000L
        val sourceCreatedAt = now - 86_400L

        DesktopTPostEngine(
            storagePaths = testPaths(),
            passphraseProvider = { "parity-pass".toCharArray() },
            publishOverride = { ev, relays ->
                if (failNextOutbox && ev.content.contains("Queued offline")) {
                    DesktopPublishReport(ev.id, emptyList(), listOf("wss://r"), emptyList())
                } else {
                    publishedEvents += ev
                    DesktopPublishReport(ev.id, relays.take(1), emptyList(), emptyList())
                }
            },
            fetchBridgeOverride = { _, canonicalUrl ->
                FacebookProfileData(
                    canonicalUrl = canonicalUrl,
                    name = "Harbor Author",
                    posts = listOf(
                        FacebookPostData(
                            fingerprint = "hrbr-1",
                            createdAtSec = sourceCreatedAt,
                            text = "Bridged post 1",
                        ),
                        FacebookPostData(
                            fingerprint = "hrbr-2",
                            createdAtSec = sourceCreatedAt - 100L,
                            text = "Bridged post 2",
                        ),
                    ),
                )
            },
        ).use { engine ->
            engine.generateAccount("DesktopMain")

            // Media folders: create, upload/link, move, copy (dedup), rename, delete (unassigns to root).
            val folder = engine.createMediaFolder("Wallpapers")
            val sha = "d".repeat(64)
            val blob = engine.addBlossomLink("https://nostr.download/$sha.png", folderId = folder.id)
            assertNotNull(blob)
            assertEquals(folder.id, blob!!.folderId)
            assertTrue(engine.copyBlobToFolder(sha, targetFolderId = null, sourceFolderId = folder.id))
            assertFalse(engine.copyBlobToFolder(sha, targetFolderId = null, sourceFolderId = folder.id))
            assertEquals(2, engine.snapshot().mediaBlobs.size)

            val renamed = engine.renameMediaFolder(folder.id, "Art")
            assertEquals("Art", renamed.name)
            engine.deleteMediaFolder(folder.id)
            assertTrue(engine.snapshot().mediaFolders.isEmpty())
            assertEquals(1, engine.snapshot().mediaBlobs.size)
            assertEquals(null, engine.snapshot().mediaBlobs.single().folderId)

            // Outbox: failed background attempt stays WAITING_NETWORK; next attempt succeeds.
            val outbox = engine.queueOutboxPost("Queued offline #nostr", contentWarning = "cw")
            assertEquals(DesktopOutboxPost.STATUS_WAITING_NETWORK, outbox.status)
            assertEquals(0, engine.processDueWork(nowSec = now, syncDueBridges = false).sentOutboxPosts)
            assertEquals(DesktopOutboxPost.STATUS_WAITING_NETWORK, engine.snapshot().outboxPosts.single().status)

            failNextOutbox = false
            assertEquals(1, engine.processDueWork(nowSec = now, syncDueBridges = false).sentOutboxPosts)
            assertEquals(DesktopOutboxPost.STATUS_SENT, engine.snapshot().outboxPosts.single().status)

            // Bridge timestamp mode: default BRIDGED_TIME vs MATCHED_TIME + Harbor auto-detect.
            val harborUrl = "https://harbor.example.com|${"1".repeat(64)}"
            val bridge = engine.addBridge(harborUrl)
            assertEquals(BridgePlatform.HARBOR, bridge.platform)
            assertEquals(social.tbone.bridge.BridgeTimestampMode.BRIDGED_TIME, bridge.timestampModeEnum)

            engine.setBridgeTimestampMode(bridge.id, social.tbone.bridge.BridgeTimestampMode.MATCHED_TIME)
            assertEquals(2, engine.syncBridgeNow(bridge.id).publishedPosts)
            val bridgedEvs = publishedEvents.filter { it.content.startsWith("Bridged post") }
            assertTrue(bridgedEvs.any { it.createdAt == sourceCreatedAt })
            assertTrue(bridgedEvs.any { it.createdAt == sourceCreatedAt - 100L })

            val exported = engine.exportBridgeBackup(bridge.id, "backup-passphrase-123")
            engine.removeBridge(bridge.id)
            val restored = engine.importBridgeBackup(exported, "backup-passphrase-123")
            assertEquals(social.tbone.bridge.BridgeTimestampMode.MATCHED_TIME, restored.timestampModeEnum)
        }
    }
}
