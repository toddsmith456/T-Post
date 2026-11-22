package social.tbone.alpine

import kotlinx.coroutines.runBlocking
import social.tbone.bridge.SocialBridgeUrlNormalizer
import social.tbone.media.BlossomLinkParser
import social.tbone.platform.desktop.DesktopStoragePaths
import social.tbone.platform.desktop.DesktopTPostEngine
import social.tbone.platform.desktop.DesktopTorProxyProvider
import java.io.File
import java.util.concurrent.CountDownLatch

fun main(args: Array<String>) {
    val version = TPostAlpineServer::class.java.`package`?.implementationVersion ?: "0.7.0"
    var host = "127.0.0.1"
    var port = 8742
    var daemon = false

    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "--version", "-v" -> { println("tpost-alpine $version (pure-musl JVM)"); return }
            "--help", "-h" -> { printUsage(); return }
            "--host" -> host = args.getOrNull(++i) ?: error("--host requires an address")
            "--port", "-p" -> port = args.getOrNull(++i)?.toIntOrNull() ?: error("--port requires a port")
            "--daemon" -> daemon = true
            "--web" -> daemon = false
            "--check-tor" -> {
                val tor = DesktopTorProxyProvider().detectLocalTor()
                println(if (tor != null) "TOR_OK ${tor.protocol.name.lowercase()}://${tor.host}:${tor.port}" else "TOR_NOT_DETECTED")
                return
            }
            "--parse-blossom" -> {
                val url = args.getOrNull(++i) ?: error("--parse-blossom requires a URL")
                val parsed = BlossomLinkParser.parse(url) ?: run { System.err.println("Invalid Blossom URL: $url"); kotlin.system.exitProcess(2) }
                println("sha256=${parsed.sha256} server=${parsed.server} mime=${parsed.guessedMime} file=${parsed.suggestedName}")
                return
            }
            "--inspect-bridge" -> {
                val url = args.getOrNull(++i) ?: error("--inspect-bridge requires a URL")
                val platform = SocialBridgeUrlNormalizer.detectPlatform(url)
                val canonical = platform?.let { SocialBridgeUrlNormalizer.normalize(it, url) }
                if (platform == null || canonical == null) { System.err.println("Unsupported bridge URL: $url"); kotlin.system.exitProcess(2) }
                println("platform=$platform handle=${SocialBridgeUrlNormalizer.displayHandle(platform, canonical)} canonical=$canonical")
                return
            }
            "--upload" -> {
                val path = args.getOrNull(++i) ?: error("--upload requires a file path")
                DesktopTPostEngine().use { engine ->
                    val blob = runBlocking { engine.uploadFileToBlossom(File(path)) }
                    println("UPLOADED sha256=${blob.sha256} url=${blob.url}")
                }
                return
            }
            "--run-due" -> {
                DesktopTPostEngine().use { engine ->
                    val s = runBlocking { engine.processDueWork() }
                    println("DUE_WORK scheduled_published=${s.publishedScheduledNotes} scheduled_failed=${s.failedScheduledNotes} dms_triggered=${s.triggeredDms} dms_published=${s.publishedDmsNotes} bridges_synced=${s.syncedBridges}")
                }
                return
            }
            "--dms-checkin" -> {
                DesktopTPostEngine().use { engine ->
                    val cfg = engine.checkInDeadManSwitch()
                    println("DMS_CHECKIN_OK lastCheckInSec=${cfg.lastCheckInSec} deadlineSec=${cfg.deadlineSec()}")
                }
                return
            }
            else -> { System.err.println("Unknown option: $arg"); printUsage(); kotlin.system.exitProcess(1) }
        }
        i++
    }

    val paths = DesktopStoragePaths()
    val server = TPostAlpineServer(host, port, paths, version)
    server.start(startBackgroundLoops = true)
    println("T-Post Alpine v$version listening on http://$host:${server.boundPort}")
    if (!daemon) println("Open in browser: ${server.accessUrl}")
    else println("OpenRC daemon mode active (dataDir=${paths.dataDir})")

    val latch = CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(Thread { server.close(); latch.countDown() })
    latch.await()
}

private fun printUsage() {
    println("T-Post Alpine (pure-musl JVM)\nUsage: tpost-alpine [--web|--daemon] [--host 127.0.0.1] [--port 8742] [--upload <file>] [--run-due] [--dms-checkin] [--check-tor] [--parse-blossom <url>] [--inspect-bridge <url>] [--version]")
}
