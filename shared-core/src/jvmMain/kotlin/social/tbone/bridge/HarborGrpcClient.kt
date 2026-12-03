package social.tbone.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import social.tbone.logging.TLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/**
 * Minimal gRPC client for reading from FUTO Harbor servers.
 *
 * gRPC is framed protobuf over HTTP/2 POST: a 5-byte prefix (1 compression
 * flag + 4-byte big-endian length) in front of every message. OkHttp already
 * negotiates HTTP/2 over TLS via ALPN, so a unary call is just a POST with
 * `content-type: application/grpc` and the framed body — no gRPC runtime, no
 * generated stubs, no new dependencies.
 *
 * Limitation (documented on purpose): OkHttp does not expose HTTP/2 trailers,
 * where gRPC normally reports `grpc-status`. A server-side error therefore
 * surfaces either as a non-200 HTTP status or as a trailers-only response with
 * no message — both are reported as [IOException] with the method name so the
 * bridge UI can show something actionable.
 *
 * The client is derived from the app's shared OkHttp client, so Tor/Orbot
 * routing applies exactly like every other social bridge fetch.
 */
internal class HarborGrpcClient(private val httpClient: OkHttpClient) {

    /**
     * Performs one unary gRPC call and returns the first (and only) response
     * message. [requestMessage] is a serialized protobuf request — may be
     * empty for request messages with no fields.
     */
    @Throws(IOException::class)
    suspend fun unary(
        serverBaseUrl: String,
        fullMethodName: String,
        requestMessage: ByteArray,
    ): ByteArray = withContext(Dispatchers.IO) {
        val base = serverBaseUrl.trim().trimEnd('/')
        require(base.startsWith("http://") || base.startsWith("https://")) {
            "Harbor server URL must be http(s), got: $serverBaseUrl"
        }
        val url = base + fullMethodName
        val request = Request.Builder()
            .url(url)
            .post(framedRequest(requestMessage).toRequestBody(GRPC_CONTENT_TYPE.toMediaType()))
            .header("te", "trailers")
            .header("grpc-accept-encoding", "identity")
            .header("user-agent", USER_AGENT)
            .build()

        TLog.d("harbor-bridge: gRPC POST %s", url)
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(
                    "Harbor server replied HTTP ${response.code} to ${fullMethodName.substringAfterLast('/')}. " +
                        "Check the server URL — a Polycentric v2 gRPC endpoint is expected.",
                )
            }
            val body = response.body
                ?: throw IOException("Harbor server returned an empty body for $fullMethodName")
            readFirstMessage(body.source())
                ?: throw IOException(
                    "Harbor server sent no message for ${fullMethodName.substringAfterLast('/')} " +
                        "(wrong server URL, non-gRPC endpoint, or the identity is unknown to it).",
                )
        }
    }

    /** 5-byte gRPC prefix (flag 0 = uncompressed) + message. */
    private fun framedRequest(message: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(message.size + 5)
        out.write(0)
        val len = message.size
        out.write((len ushr 24) and 0xFF)
        out.write((len ushr 16) and 0xFF)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
        out.write(message, 0, message.size)
        return out.toByteArray()
    }

    /**
     * Reads length-prefixed frames until the first DATA message. Flag 2 marks
     * the trailers-only frame (a status error with no message) and ends the
     * scan. Flag 1 (compressed) is decoded defensively even though the request
     * only advertises identity encoding.
     */
    private fun readFirstMessage(source: BufferedSource): ByteArray? {
        if (source.exhausted()) return null
        val prefix = readExact(source, 5) ?: return null
        val flag = prefix[0].toInt() and 0xFF
        var len = 0
        for (i in 0..3) len = (len shl 8) or (prefix[i + 1].toInt() and 0xFF)
        val payload: ByteArray? = when (flag) {
            0, 1 -> readExact(source, len)
            2 -> null // trailers-only response — grpc-status error, no message
            else -> throw IOException("Harbor gRPC stream sent an invalid frame flag $flag")
        }
        return if (flag == 1 && payload != null) gunzip(payload) else payload
    }

    private fun readExact(source: BufferedSource, count: Int): ByteArray? {
        val buf = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = source.read(buf, read, count - read)
            if (n == -1) return null // truncated stream
            read += n
        }
        return buf
    }

    private fun gunzip(payload: ByteArray): ByteArray =
        GZIPInputStream(payload.inputStream()).use { it.readBytes() }

    companion object {
        private const val GRPC_CONTENT_TYPE = "application/grpc"
        private const val USER_AGENT = "T-Post/0.9 (Harbor bridge; Polycentric v2)"
    }
}