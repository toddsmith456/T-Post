package social.tbone.bridge

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import social.tbone.Tunables
import social.tbone.nostr.Event
import social.tbone.nostr.relay.ClientMessage
import social.tbone.nostr.relay.RelayConnection
import social.tbone.nostr.relay.RelayMessage
import social.tbone.nostr.relay.RelayPool
import social.tbone.settings.AppSettings
import social.tbone.settings.OrbotHelper
import social.tbone.settings.OrbotStatus
import timber.log.Timber
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class BridgePublishReport(
    val acceptedRelays: List<String>,
    val rejectedRelays: List<String>,
    val failedRelays: List<String>,
) {
    val succeeded: Boolean get() = acceptedRelays.isNotEmpty()
}

/**
 * Publishes signed Nostr events directly to relays and waits for NIP-01 `OK`
 * confirmations.
 *
 * Why a dedicated one-shot publisher instead of only calling [RelayPool.publish]:
 * T-Post does not hold persistent relay WebSockets open, and AlarmManager
 * wakeups can start the process cold in the background. Opening short-lived
 * connections per publish batch (honouring T-Post's Tor/Orbot proxy setting)
 * guarantees events actually land on relays and lets us retry on the next alarm
 * if the device was offline.
 */
@Singleton
class BridgeRelayPublisher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appSettings: AppSettings,
    private val relayPool: RelayPool,
) {

    /**
     * Publishes [event] concurrently to [relayUrls] and waits up to [timeoutMs]
     * for NIP-01 `["OK", eventId, true|false, ...]` responses.
     */
    suspend fun publish(
        event: Event,
        relayUrls: List<String>,
        timeoutMs: Long = 12_000L,
    ): BridgePublishReport = withContext(Dispatchers.IO) {
        // Also broadcast to any already-live pool connections.
        runCatching { relayPool.publish(event) }

        val targets = relayUrls
            .map { RelayPool.normalize(it) }
            .filter { RelayPool.isValidRelayUrl(it) }
            .distinct()
            .ifEmpty { Tunables.NEW_INSTALL_RELAYS.take(6) }

        val client = buildClient()
        val payload = ClientMessage.Publish(event).toJson()

        val results = coroutineScope {
            targets.map { url ->
                async {
                    url to publishToSingleRelay(client, url, event.id, payload, timeoutMs)
                }
            }.awaitAll()
        }

        val accepted = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        val failed = mutableListOf<String>()

        for ((url, status) in results) {
            when (status) {
                SingleRelayResult.ACCEPTED -> accepted += url
                SingleRelayResult.REJECTED -> rejected += url
                SingleRelayResult.FAILED -> failed += url
            }
        }

        Timber.i(
            "fb-bridge: published %s (kind %d) -> accepted=%d rejected=%d failed=%d",
            event.id.take(10),
            event.kind,
            accepted.size,
            rejected.size,
            failed.size,
        )

        BridgePublishReport(
            acceptedRelays = accepted,
            rejectedRelays = rejected,
            failedRelays = failed,
        )
    }

    private suspend fun buildClient(): OkHttpClient {
        val useTor = runCatching { appSettings.torEnabled.first() }.getOrDefault(false)
        val status = if (useTor) OrbotHelper.getStatus(context) else null
        val connected = status as? OrbotStatus.InstalledAndConnected
        return RelayConnection.buildClient(
            useTor = useTor,
            proxyType = connected?.proxyType ?: Proxy.Type.HTTP,
            torPort = connected?.port ?: Tunables.TOR_HTTP_PROXY_PORT,
        ).newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private enum class SingleRelayResult { ACCEPTED, REJECTED, FAILED }

    private suspend fun publishToSingleRelay(
        client: OkHttpClient,
        relayUrl: String,
        eventId: String,
        payloadJson: String,
        timeoutMs: Long,
    ): SingleRelayResult {
        val outcome = CompletableDeferred<SingleRelayResult>()
        val request = Request.Builder().url(relayUrl).build()

        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!webSocket.send(payloadJson)) {
                        outcome.complete(SingleRelayResult.FAILED)
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val parsed = RelayMessage.parse(text)
                    if (parsed is RelayMessage.Ok && parsed.eventId == eventId) {
                        outcome.complete(
                            if (parsed.accepted) SingleRelayResult.ACCEPTED
                            else SingleRelayResult.REJECTED,
                        )
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Timber.d("fb-bridge: relay %s failed: %s", relayUrl, t.message)
                    outcome.complete(SingleRelayResult.FAILED)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    outcome.complete(SingleRelayResult.FAILED)
                }
            },
        )

        return try {
            withTimeoutOrNull(timeoutMs) { outcome.await() } ?: SingleRelayResult.FAILED
        } finally {
            runCatching { socket.close(1000, "done") }
        }
    }
}
