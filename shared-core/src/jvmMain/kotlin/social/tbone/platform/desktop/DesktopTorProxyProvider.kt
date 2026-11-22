package social.tbone.platform.desktop

import okhttp3.OkHttpClient
import social.tbone.platform.PlatformTorProxy
import social.tbone.platform.TorProxyEndpoint
import social.tbone.platform.TorProxyProtocol
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit

class DesktopTorProxyProvider(
    private val candidates: List<TorProxyEndpoint> = DEFAULT_CANDIDATES,
) : PlatformTorProxy {

    override fun detectLocalTor(timeoutMs: Int): TorProxyEndpoint? {
        for (candidate in candidates) {
            if (isReachable(candidate.host, candidate.port, timeoutMs)) return candidate
        }
        return null
    }

    fun buildHttpClient(
        useTor: Boolean,
        endpoint: TorProxyEndpoint? = if (useTor) detectLocalTor() else null,
        killSwitch: Boolean = true,
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(if (useTor) 30 else 15, TimeUnit.SECONDS)
            .readTimeout(if (useTor) 45 else 25, TimeUnit.SECONDS)
            .writeTimeout(if (useTor) 45 else 25, TimeUnit.SECONDS)

        if (useTor) {
            val active = endpoint ?: if (killSwitch) {
                TorProxyEndpoint("127.0.0.1", 9, TorProxyProtocol.SOCKS5)
            } else {
                null
            }
            if (active != null) {
                val proxyType = when (active.protocol) {
                    TorProxyProtocol.SOCKS5 -> Proxy.Type.SOCKS
                    TorProxyProtocol.HTTP -> Proxy.Type.HTTP
                }
                builder.proxy(Proxy(proxyType, InetSocketAddress(active.host, active.port)))
            }
        }
        return builder.build()
    }

    private fun isReachable(host: String, port: Int, timeoutMs: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    companion object {
        val DEFAULT_CANDIDATES = listOf(
            TorProxyEndpoint("127.0.0.1", 9050, TorProxyProtocol.SOCKS5),
            TorProxyEndpoint("127.0.0.1", 9150, TorProxyProtocol.SOCKS5),
            TorProxyEndpoint("127.0.0.1", 8118, TorProxyProtocol.HTTP),
        )
    }
}
