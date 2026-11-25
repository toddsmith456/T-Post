package social.tbone.desktop

import social.tbone.bridge.BridgePlatform
import social.tbone.bridge.FacebookProfileData
import social.tbone.nostr.Event
import social.tbone.platform.desktop.DesktopAppStateData
import social.tbone.platform.desktop.DesktopBackgroundScheduler
import social.tbone.platform.desktop.DesktopPublishReport
import social.tbone.platform.desktop.DesktopRelayPublisher
import social.tbone.platform.desktop.DesktopStoragePaths
import social.tbone.platform.desktop.DesktopTPostEngine
import social.tbone.platform.desktop.DesktopTorProxyProvider
import social.tbone.platform.desktop.DesktopVaultPassphrase

class DesktopAppController(
    val storagePaths: DesktopStoragePaths = DesktopStoragePaths(),
    val torProvider: DesktopTorProxyProvider = DesktopTorProxyProvider(),
    val scheduler: DesktopBackgroundScheduler = DesktopBackgroundScheduler(),
    passphraseProvider: () -> CharArray = {
        // 0.8.2: never fall back to the public 0.8.x literal. See
        // DesktopVaultPassphrase — explicit env var, else a per-install vault.key.
        DesktopVaultPassphrase.resolve(java.io.File(storagePaths.dataDir)).toCharArray()
    },
    publishOverride: (suspend (Event, List<String>) -> DesktopPublishReport)? = null,
    fetchBridgeOverride: (suspend (BridgePlatform, String) -> FacebookProfileData)? = null,
) : AutoCloseable {

    val engine: DesktopTPostEngine = DesktopTPostEngine(
        storagePaths = storagePaths,
        torProvider = torProvider,
        scheduler = scheduler,
        relayPublisher = DesktopRelayPublisher(torProvider),
        passphraseProvider = passphraseProvider,
        publishOverride = publishOverride,
        fetchBridgeOverride = fetchBridgeOverride,
    )

    fun snapshot(): DesktopAppStateData = engine.snapshot()

    fun startBackgroundLoops(intervalMs: Long = 30_000L) = engine.startBackgroundLoops(intervalMs)

    override fun close() {
        engine.close()
    }
}
