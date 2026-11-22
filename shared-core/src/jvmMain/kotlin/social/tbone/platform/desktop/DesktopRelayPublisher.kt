package social.tbone.platform.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import social.tbone.Tunables
import social.tbone.di.ImageClientProvider
import social.tbone.media.blossom.BlossomServerUrl
import social.tbone.media.blossom.BlossomUploadResult
import social.tbone.nostr.Event
import social.tbone.nostr.relay.ClientMessage
import social.tbone.nostr.relay.RelayMessage
import social.tbone.nostr.relay.RelayPool
import social.tbone.platform.TorProxyEndpoint
import social.tbone.platform.TorProxyProtocol

data class DesktopPublishReport(
    val eventId: String,
    val acceptedRelays: List<String>,
    val rejectedRelays: List<String>,
    val failedRelays: List<String>,
) {
    val succeeded: Boolean get() = acceptedRelays.isNotEmpty()
}

class DesktopRelayPublisher(
    private val torProvider: DesktopTorProxyProvider = DesktopTorProxyProvider(),
    private val customClientProvider: (() -> OkHttpClient)? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun buildClient(
        torRequired: Boolean,
        customTorHost: String = "127.0.0.1",
        customTorPort: Int = 9050,
    ): OkHttpClient {
        customClientProvider?.let { return it() }
        val endpoint = if (torRequired) {
            torProvider.detectLocalTor(timeoutMs = 300) ?: TorProxyEndpoint(
                host = customTorHost.ifBlank { "127.0.0.1" },
                port = customTorPort.takeIf { it in 1..65535 } ?: 9050,
                protocol = if (customTorPort == 8118) TorProxyProtocol.HTTP else TorProxyProtocol.SOCKS5,
            ).takeIf { probeCustom(it) }
        } else {
            null
        }
        val client = torProvider.buildHttpClient(
            useTor = torRequired,
            endpoint = endpoint,
            killSwitch = true,
        )
        ImageClientProvider.update(client)
        return client
    }

    private fun probeCustom(endpoint: TorProxyEndpoint): Boolean =
        DesktopTorProxyProvider(listOf(endpoint)).detectLocalTor(timeoutMs = 250) != null

    suspend fun publish(
        event: Event,
        relayUrls: List<String>,
        torRequired: Boolean = false,
        customTorHost: String = "127.0.0.1",
        customTorPort: Int = 9050,
        timeoutMs: Long = 10_000L,
    ): DesktopPublishReport = withContext(Dispatchers.IO) {
        val targets = relayUrls
            .map { RelayPool.normalize(it) }
            .filter { RelayPool.isValidRelayUrl(it) }
            .distinct()
            .ifEmpty { Tunables.NEW_INSTALL_RELAYS.take(6) }

        val client = buildClient(torRequired, customTorHost, customTorPort)
        val payload = ClientMessage.Publish(event).toJson()

        val results = coroutineScope {
            targets.map { url ->
                async { url to publishSingle(client, url, event.id, payload, timeoutMs) }
            }.awaitAll()
        }

        val accepted = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for ((url, st) in results) {
            when (st) {
                SingleResult.ACCEPTED -> accepted += url
                SingleResult.REJECTED -> rejected += url
                SingleResult.FAILED -> failed += url
            }
        }
        DesktopPublishReport(event.id, accepted, rejected, failed)
    }

    suspend fun listBlossomBlobs(
        serverBaseUrl: String,
        pubkeyHex: String,
        authHeader: String?,
        client: OkHttpClient,
    ): List<BlossomUploadResult> = withContext(Dispatchers.IO) {
        val base = BlossomServerUrl.normalize(serverBaseUrl) ?: serverBaseUrl.trimEnd('/')
        val reqBuilder = Request.Builder()
            .url("$base/list/${pubkeyHex.lowercase()}")
            .header("Accept", "application/json")
        if (!authHeader.isNullOrBlank()) reqBuilder.header("Authorization", authHeader)
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Blossom /list failed on $base (HTTP ${resp.code})")
            }
            val body = resp.body?.string().orEmpty()
            val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return@withContext emptyList()
            arr.mapNotNull { el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                val url = obj["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val sha = obj["sha256"]?.jsonPrimitive?.content?.lowercase() ?: return@mapNotNull null
                val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
                val type = obj["type"]?.jsonPrimitive?.content ?: "application/octet-stream"
                BlossomUploadResult(url = url, sha256 = sha, size = size, type = type)
            }
        }
    }

    suspend fun mirrorBlossomBlob(
        sourceUrl: String,
        targetServer: String,
        authHeader: String,
        client: OkHttpClient,
    ): BlossomUploadResult = withContext(Dispatchers.IO) {
        val base = BlossomServerUrl.normalize(targetServer) ?: targetServer.trimEnd('/')
        val payload = """{"url":"${sourceUrl.replace("\"", "\\\"")}"}"""
        val req = Request.Builder()
            .url("$base/mirror")
            .header("Authorization", authHeader)
            .header("Content-Type", "application/json")
            .put(payload.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val reason = resp.header(BlossomServerUrl.REASON_HEADER) ?: body.take(200)
                throw IllegalStateException("Mirror to $base failed (HTTP ${resp.code}): $reason")
            }
            val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            val url = obj?.get("url")?.jsonPrimitive?.content ?: sourceUrl
            val sha = obj?.get("sha256")?.jsonPrimitive?.content?.lowercase().orEmpty()
            val size = obj?.get("size")?.jsonPrimitive?.longOrNull ?: 0L
            val type = obj?.get("type")?.jsonPrimitive?.content ?: "application/octet-stream"
            BlossomUploadResult(url = url, sha256 = sha, size = size, type = type)
        }
    }

    private enum class SingleResult { ACCEPTED, REJECTED, FAILED }

    private suspend fun publishSingle(
        client: OkHttpClient,
        relayUrl: String,
        eventId: String,
        payload: String,
        timeoutMs: Long,
    ): SingleResult {
        val deferred = CompletableDeferred<SingleResult>()
        val request = runCatching { Request.Builder().url(relayUrl).build() }.getOrNull()
            ?: return SingleResult.FAILED

        val ws = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!webSocket.send(payload)) deferred.complete(SingleResult.FAILED)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val parsed = RelayMessage.parse(text)
                    if (parsed is RelayMessage.Ok && parsed.eventId == eventId) {
                        deferred.complete(if (parsed.accepted) SingleResult.ACCEPTED else SingleResult.REJECTED)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    deferred.complete(SingleResult.FAILED)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    deferred.complete(SingleResult.FAILED)
                }
            },
        )

        val result = withTimeoutOrNull(timeoutMs) { deferred.await() } ?: SingleResult.FAILED
        runCatching { ws.close(1000, "done") }
        return result
    }
}
