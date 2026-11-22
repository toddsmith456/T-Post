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

            val (_, bBody) = post("/api/bridges/add", """{"url":"https://bsky.app/profile/alice.bsky.social"}""")
            val bridgeId = Regex(""""id":"([^"]+)"""").find(bBody)!!.groupValues[1]
            assertTrue(post("/api/bridges/sync", """{"id":"$bridgeId"}""").second.contains("Published 1"))

            val (_, nBody) = post("/api/notes/compose", """{"content":"Scheduled from Alpine","contentWarning":"cw","delayMinutes":5}""")
            val noteId = Regex(""""id":"([^"]+)"""").find(nBody)!!.groupValues[1]
            assertTrue(post("/api/notes/publish", """{"id":"$noteId"}""").second.contains("\"ok\":true"))

            assertEquals(200, post("/api/dms/arm", """{"enabled":true,"intervalHours":48,"hidden":false}""").first)
            assertEquals(200, post("/api/dms/checkin", "{}").first)
            assertEquals(200, post("/api/security/pin/set", """{"pin":"9876"}""").first)
            assertTrue(post("/api/security/pin/verify", """{"pin":"9876"}""").second.contains("\"ok\":true"))
        }
    }
}
