package social.tbone.platform

import java.io.File

enum class TorProxyProtocol { SOCKS5, HTTP }

data class TorProxyEndpoint(
    val host: String,
    val port: Int,
    val protocol: TorProxyProtocol,
)

interface PlatformStoragePaths {
    val dataDir: String
    val configDir: String
    val cacheDir: String
    fun ensureDirectories()
}

interface PlatformKeyVault {
    fun putPrivateKey(pubkeyHex: String, privkeyHex: String)
    fun getPrivateKey(pubkeyHex: String): String?
    fun removePrivateKey(pubkeyHex: String)
    fun listPubkeys(): Set<String>
    fun wipeAll()
}

interface PlatformTorProxy {
    fun detectLocalTor(timeoutMs: Int = 250): TorProxyEndpoint?
}

interface PlatformScheduler {
    fun scheduleOneShot(jobId: String, delayMs: Long, action: suspend () -> Unit)
    fun schedulePeriodic(jobId: String, initialDelayMs: Long, intervalMs: Long, action: suspend () -> Unit)
    fun cancel(jobId: String)
    fun activeJobIds(): Set<String>
    fun shutdown()
}

interface PlatformMediaTranscoder {
    fun isFfmpegAvailable(): Boolean
    fun buildTranscodeCommand(input: File, output: File, maxHeight: Int = 720, crf: Int = 24): List<String>
}
