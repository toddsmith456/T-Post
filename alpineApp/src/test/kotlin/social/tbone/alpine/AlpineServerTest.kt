package social.tbone.alpine

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.tbone.bridge.FacebookPostData
import social.tbone.bridge.FacebookProfileData
import social.tbone.platform.desktop.DesktopPublishReport
import social.tbone.platform.desktop.DesktopStoragePaths

class AlpineServerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val client = OkHttpClient()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    @Test
    fun alpineServerFullToolboxApiWorksEndToEnd() {
        val paths = DesktopStoragePaths(
            env = mapOf(
                "XDG_DATA_HOME" to tmp.newFolder("data").path,
                "XDG_CONFIG_HOME" to tmp.newFolder("config").path,
                "XDG_CACHE_HOME" to tmp.newFolder("cache").path,
            ),
            osName = "Linux",
            userHome = tmp.root.path,
        )

        TPostAlpineServer(
            bindHost = "127.0.0.1",
            requestedPort = 0,
            storagePaths = paths,
            appVersion = "0.7.0-test",
            authToken = "test-alpine-token",
            passphraseProvider = { "alpine-test-pass".toCharArray() },
            publishOverride = { ev, relays -> DesktopPublishReport(ev.id, relays.take(1), emptyList(), emptyList()) },
            fetchBridgeOverride = { _, url ->
                FacebookProfileData(canonicalUrl = url, name = "Alpine Test Channel", posts = listOf(FacebookPostData(fingerprint = "alpine-post-1", createdAtSec = System.currentTimeMillis() / 1000L - 30, text = "Pure-musl Nostr bridge test")))
            },
        ).use { srv ->
            val base = "http://127.0.0.1:${srv.start(startBackgroundLoops = false)}"

            client.newCall(Request.Builder().url("$base/api/status").build()).execute().use { assertEquals(401, it.code) }

            fun post(path: String, bodyJson: String): Pair<Int, String> =
                client.newCall(Request.Builder().url("$base$path").header("Authorization", "Bearer test-alpine-token").post(bodyJson.toRequestBody(jsonType)).build())
                    .execute().use { it.code to it.body?.string().orEmpty() }

            assertTrue(post("/api/keys/generate", """{"label":"AlpineNode"}""").second.contains("npub1"))
            assertTrue(post("/api/keys/selfcheck", "{}").second.contains("\"ok\":true"))

            val sha = "a".repeat(64)
            assertTrue(post("/api/media/link", """{"url":"https://blossom.primal.net/$sha.jpg"}""").second.contains(sha))
            val (_, fBody) = post("/api/media/folders/create", """{"name":"Uploads"}""")
            val folderId = Regex(""""id":"([^"]+)"""").find(fBody)!!.groupValues[1]
            assertEquals(200, post("/api/media/move", """{"sha256":"$sha","targetFolderId":"$folderId"}""").first)

            val (_, bBody) = post("/api/bridges/add", """{"url":"https://bsky.app/profile/alice.bsky.social"}""")
            val bridgeId = Regex(""""id":"([^"]+)"""").find(bBody)!!.groupValues[1]
            assertEquals(200, post("/api/bridges/timestamp", """{"id":"$bridgeId","timestampMode":"matched"}""").first)
            assertTrue(post("/api/bridges/sync", """{"id":"$bridgeId"}""").second.contains("Published 1"))

            val (_, oBody) = post("/api/outbox/queue", """{"content":"Queued from Alpine"}""")
            val outboxId = Regex(""""id":"([^"]+)"""").find(oBody)!!.groupValues[1]
            assertTrue(post("/api/outbox/send", """{"id":"$outboxId"}""").second.contains("\"ok\":true"))

            val (_, nBody) = post("/api/notes/compose", """{"content":"Scheduled from Alpine","contentWarning":"cw","delayMinutes":5}""")
            val noteId = Regex(""""id":"([^"]+)"""").find(nBody)!!.groupValues[1]
            assertTrue(post("/api/notes/publish", """{"id":"$noteId"}""").second.contains("\"ok\":true"))

            assertEquals(200, post("/api/dms/arm", """{"enabled":true,"intervalHours":48,"hidden":false}""").first)
            assertEquals(200, post("/api/dms/checkin", "{}").first)
            assertEquals(200, post("/api/security/pin/set", """{"pin":"9876"}""").first)
            assertTrue(post("/api/security/pin/verify", """{"pin":"9876"}""").second.contains("\"ok\":true"))
        }
    }

    /**
     * 0.8.2 hardened the only auth gate in front of `/api/keys` and
     * `/api/security/duress-wipe`. Pinned here: the query-string token path is
     * gone, a wrong bearer is rejected, and the UI no longer receives the token
     * anywhere except the URL fragment.
     */
    @Test
    fun authIsBearerOnlyAndTokenIsNotServedInThePage() {
        val paths = DesktopStoragePaths(
            env = mapOf(
                "XDG_DATA_HOME" to tmp.newFolder("d2").path,
                "XDG_CONFIG_HOME" to tmp.newFolder("c2").path,
                "XDG_CACHE_HOME" to tmp.newFolder("k2").path,
            ),
            osName = "Linux",
            userHome = tmp.root.path,
        )

        TPostAlpineServer(
            bindHost = "127.0.0.1",
            requestedPort = 0,
            storagePaths = paths,
            appVersion = "0.8.2-test",
            authToken = "test-alpine-token",
            passphraseProvider = { "alpine-test-pass-2".toCharArray() },
        ).use { srv ->
            val base = "http://127.0.0.1:${srv.start(startBackgroundLoops = false)}"

            // The old style: token in the query string.
            client.newCall(Request.Builder().url("$base/api/status?token=test-alpine-token").build())
                .execute().use { assertEquals(401, it.code) }

            // Wrong bearer token.
            client.newCall(Request.Builder().url("$base/api/status").header("Authorization", "Bearer nope").build())
                .execute().use { assertEquals(401, it.code) }

            // Right token, but for a destructive endpoint reached over a query string.
            client.newCall(
                Request.Builder().url("$base/api/security/duress-wipe?token=test-alpine-token")
                    .post("{}".toRequestBody(jsonType)).build(),
            ).execute().use { assertEquals(401, it.code) }

            // Correct bearer works and the page must not embed the token.
            client.newCall(Request.Builder().url("$base/").header("Authorization", "Bearer test-alpine-token").build())
                .execute().use { res ->
                    assertEquals(200, res.code)
                    val html = res.body?.string().orEmpty()
                    assertTrue(html.contains("0.8.2-test"))
                    assertTrue("token must be read from location.hash", html.contains("location.hash"))
                    assertTrue("token must not be baked into the page", !html.contains("test-alpine-token"))
                }
        }
    }
}
