package social.tbone.platform.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import social.tbone.Tunables
import social.tbone.bridge.BridgePlatform
import social.tbone.bridge.ExportedBridgeAccount
import social.tbone.bridge.ExportedBridgeConfig
import social.tbone.bridge.ExportedBridgedPost
import social.tbone.bridge.FacebookBridgeBackupCrypto
import social.tbone.bridge.FacebookBridgeBackupPayload
import social.tbone.bridge.FacebookBridgeNoteBuilder
import social.tbone.bridge.FacebookProfileData
import social.tbone.bridge.FacebookProfileFetcher
import social.tbone.bridge.SocialBridgeFetcher
import social.tbone.bridge.SocialBridgeUrlNormalizer
import social.tbone.bridge.UploadedBridgeMedia
import social.tbone.media.BlossomLinkParser
import social.tbone.media.FileKinds
import social.tbone.media.LinkedMediaDownloadRequest
import social.tbone.media.LinkedMediaDownloadStage
import social.tbone.media.LinkedMediaInfo
import social.tbone.media.blossom.BlossomAuth
import social.tbone.media.blossom.BlossomClient
import social.tbone.media.blossom.BlossomServerPool
import social.tbone.media.blossom.BlossomServerUrl
import social.tbone.nostr.Crypto
import social.tbone.nostr.Event
import social.tbone.nostr.EventKind
import social.tbone.nostr.Nip19
import social.tbone.nostr.Nip88
import social.tbone.nostr.UnsignedEvent
import social.tbone.nostr.hexToBytes
import social.tbone.nostr.relay.RelayPool
import social.tbone.platform.TorProxyEndpoint
import social.tbone.security.PinHasher
import java.io.File
import java.util.UUID

data class BridgeSyncSummary(
    val bridgeId: String,
    val platform: BridgePlatform,
    val fetchedPosts: Int,
    val publishedPosts: Int,
    val skippedAlreadySynced: Int,
    val error: String? = null,
)

data class DueWorkSummary(
    val publishedScheduledNotes: Int,
    val failedScheduledNotes: Int,
    val triggeredDms: Boolean,
    val publishedDmsNotes: Int,
    val syncedBridges: Int,
)

class DesktopTPostEngine(
    val storagePaths: DesktopStoragePaths = DesktopStoragePaths(),
    val torProvider: DesktopTorProxyProvider = DesktopTorProxyProvider(),
    val scheduler: DesktopBackgroundScheduler = DesktopBackgroundScheduler(),
    val relayPublisher: DesktopRelayPublisher = DesktopRelayPublisher(torProvider),
    val bridgeFetcher: SocialBridgeFetcher = SocialBridgeFetcher(FacebookProfileFetcher()),
    /**
     * Vault passphrase. Defaults to `TPOST_VAULT_PASSPHRASE` when set, otherwise a
     * per-install random key in `<dataDir>/vault.key` (0600).
     *
     * 0.8.1 and earlier defaulted to the literal `"tpost-desktop-local"`, which is
     * published in this repository — every vault written by those versions is
     * readable by anyone holding the file. [DesktopVaultPassphrase] adds the
     * machine key and `init` re-encrypts a legacy vault once, on first launch.
     */
    passphraseProvider: () -> CharArray = { DesktopVaultPassphrase.resolve(File(storagePaths.dataDir)).toCharArray() },
    private val publishOverride: (suspend (Event, List<String>) -> DesktopPublishReport)? = null,
    private val fetchBridgeOverride: (suspend (BridgePlatform, String) -> FacebookProfileData)? = null,
) : AutoCloseable {

    /** Non-null when the vault was migrated, or could not be opened, at startup. */
    var lastVaultMigration: String? = null
        private set

    val vault: DesktopKeyVault
    val store: DesktopStateStore
    val mediaDownloader: DesktopMediaDownloader

    init {
        storagePaths.ensureDirectories()
        vault = DesktopKeyVault(
            vaultFile = File(storagePaths.dataDir, "vault.enc"),
            passphraseProvider = passphraseProvider,
            // Opens (once) a vault written by <= 0.8.1 so it can be re-encrypted
            // with real key material instead of the public literal.
            legacyPassphraseProvider = { DesktopVaultPassphrase.LEGACY_COMPROMISED_PASSPHRASE.toCharArray() },
        )
        runCatching { vault.migrateIfNeeded() }
            .onSuccess { migrated ->
                if (migrated) {
                    lastVaultMigration = "vault.enc re-encrypted: it was written with the public 0.8.1 default passphrase"
                }
            }
            .onFailure { error ->
                lastVaultMigration = error.message
                // Fail closed: never run alongside a vault we cannot read, or a
                // later write would replace the user's keys with an empty vault.
                throw error
            }
        store = DesktopStateStore(File(storagePaths.dataDir, "state.json"))
        mediaDownloader = DesktopMediaDownloader(File(storagePaths.cacheDir))
        val sec = store.read().security
        relayPublisher.buildClient(sec.torRequired, sec.customTorHost, sec.customTorPort)
    }

    fun snapshot(): DesktopAppStateData = store.read()

    fun generateAccount(label: String = ""): DesktopAccountRecord {
        val (privBytes, pubHex) = Crypto.generateKeyPair()
        val privHex = privBytes.joinToString("") { "%02x".format(it) }
        try {
            vault.putPrivateKey(pubHex, privHex)
        } finally {
            privBytes.fill(0)
        }
        val npub = Nip19.hexToNpub(pubHex)
        val record = DesktopAccountRecord(pubHex, npub, label.trim().ifEmpty { "Account ${npub.take(12)}" })
        store.update { s ->
            s.copy(accounts = s.accounts.filterNot { it.pubkeyHex == pubHex } + record, activePubkeyHex = pubHex)
        }
        return record
    }

    fun importPrivateKey(nsecOrHex: String, label: String = ""): DesktopAccountRecord {
        val raw = nsecOrHex.trim()
        val privHex = when {
            raw.startsWith("nsec1", ignoreCase = true) || raw.startsWith("nostr:nsec1", ignoreCase = true) ->
                Nip19.nsecToHex(raw) ?: throw IllegalArgumentException("Invalid nsec1 private key.")
            raw.length == 64 && raw.all { it.lowercaseChar() in "0123456789abcdef" } -> raw.lowercase()
            else -> throw IllegalArgumentException("Enter a valid nsec1… or 64-character hex private key.")
        }
        val privBytes = privHex.hexToBytes()
        val pubHex = try {
            Crypto.derivePublicKey(privBytes)
        } finally {
            privBytes.fill(0)
        }
        vault.putPrivateKey(pubHex, privHex)
        val npub = Nip19.hexToNpub(pubHex)
        val record = DesktopAccountRecord(pubHex, npub, label.trim().ifEmpty { "Imported ${npub.take(12)}" })
        store.update { s ->
            s.copy(accounts = s.accounts.filterNot { it.pubkeyHex == pubHex } + record, activePubkeyHex = pubHex)
        }
        return record
    }

    fun exportNsec(pubkeyHex: String): String {
        val privHex = vault.getPrivateKey(pubkeyHex)
            ?: throw IllegalStateException("No private key found in vault for $pubkeyHex")
        return Nip19.hexToNsec(privHex)
    }

    fun setActiveAccount(pubkeyHex: String): DesktopAppStateData = store.update { s ->
        require(s.accounts.any { it.pubkeyHex == pubkeyHex }) { "Unknown account $pubkeyHex" }
        s.copy(activePubkeyHex = pubkeyHex)
    }

    fun removeAccount(pubkeyHex: String): DesktopAppStateData {
        vault.removePrivateKey(pubkeyHex)
        return store.update { s ->
            val remaining = s.accounts.filterNot { it.pubkeyHex == pubkeyHex }
            val nextActive = if (s.activePubkeyHex == pubkeyHex) remaining.firstOrNull()?.pubkeyHex else s.activePubkeyHex
            s.copy(accounts = remaining, activePubkeyHex = nextActive)
        }
    }

    fun activePubkeyOrNull(): String? {
        val s = store.read()
        return s.activePubkeyHex?.takeIf { vault.getPrivateKey(it) != null }
            ?: s.accounts.firstOrNull { vault.getPrivateKey(it.pubkeyHex) != null }?.pubkeyHex
    }

    fun ensureActiveSigner(): DesktopLocalKeySigner {
        val pub = activePubkeyOrNull() ?: generateAccount("Default").pubkeyHex
        return DesktopLocalKeySigner(pub, vault)
    }

    suspend fun runSchnorrSelfCheck(pubkeyHex: String = ensureActiveSigner().pubkey): Result<String> {
        val signer = DesktopLocalKeySigner(pubkeyHex, vault)
        val unsigned = UnsignedEvent(
            pubkey = pubkeyHex,
            createdAt = System.currentTimeMillis() / 1000L,
            kind = EventKind.TEXT_NOTE,
            tags = emptyList(),
            content = "T-Post Desktop/Alpine Schnorr self-check",
        )
        return signer.signEvent(unsigned).map { ev ->
            check(ev.verify()) { "Signed event failed BIP-340 verification" }
            ev.id
        }
    }

    fun addBlossomLink(rawUrl: String, customName: String? = null): DesktopBlossomBlob? {
        val parsed = BlossomLinkParser.parse(rawUrl, customName) ?: return null
        val blob = DesktopBlossomBlob(
            sha256 = parsed.sha256,
            url = parsed.url,
            server = parsed.server,
            filename = parsed.suggestedName,
            mime = parsed.guessedMime,
            source = "LINKED",
        )
        store.update { s ->
            val dedup = s.mediaBlobs.filterNot { it.sha256 == blob.sha256 && it.url == blob.url }
            s.copy(mediaBlobs = listOf(blob) + dedup)
        }
        return blob
    }

    suspend fun uploadFileToBlossom(
        file: File,
        preferredServer: String? = null,
    ): DesktopBlossomBlob = withContext(Dispatchers.IO) {
        require(file.exists() && file.isFile) { "File not found: ${file.path}" }
        val state = store.read()
        val signer = ensureActiveSigner()
        val hash = BlossomClient.sha256Hex(file)
        val mime = FileKinds.mimeFor(null, file.name)
        val ext = file.extension.lowercase()
        val candidates = BlossomServerPool.orderedCandidates(
            pool = state.blossomServers,
            preferred = preferredServer?.let { BlossomServerUrl.normalize(it) },
            default = BlossomServerUrl.normalize(state.defaultBlossomServer),
        )
        require(candidates.isNotEmpty()) { "Configure at least one Blossom server in Settings." }

        val authHeader = BlossomAuth.header(
            signer = signer,
            type = BlossomAuth.TYPE_UPLOAD,
            alt = "Upload ${file.name}",
            hash = hash,
            size = file.length(),
            servers = candidates,
        )
        val http = relayPublisher.buildClient(
            state.security.torRequired,
            state.security.customTorHost,
            state.security.customTorPort,
        )
        val client = BlossomClient(http)
        val failures = mutableListOf<String>()

        for (server in candidates) {
            try {
                val res = client.upload(
                    file = file,
                    mime = mime,
                    serverBaseUrl = server,
                    authHeader = authHeader,
                    hash = hash,
                    extension = ext,
                )
                val blob = DesktopBlossomBlob(
                    sha256 = (res.sha256 ?: hash).lowercase(),
                    url = res.url ?: BlossomServerUrl.blob(server, hash, ext),
                    server = server,
                    filename = file.name,
                    mime = res.type?.takeIf { it.isNotBlank() } ?: mime,
                    sizeBytes = res.size?.takeIf { it > 0L } ?: file.length(),
                    source = "UPLOADED",
                )
                store.update { s ->
                    val dedup = s.mediaBlobs.filterNot { it.sha256 == blob.sha256 }
                    s.copy(mediaBlobs = listOf(blob) + dedup)
                }
                return@withContext blob
            } catch (e: Exception) {
                failures += "${BlossomServerUrl.domain(server)}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        throw IllegalStateException("Upload failed on all Blossom servers: ${failures.joinToString("; ")}")
    }

    fun detectDownloaderTools(): DesktopDownloaderAvailability = mediaDownloader.detectTools()

    private fun activeProxyUrlForDownloader(state: DesktopAppStateData): String? {
        val tor = detectTor()
        if (state.security.torRequired && tor == null) {
            throw IllegalStateException("Tor kill-switch is active but no Tor proxy is reachable")
        }
        return tor?.let {
            val scheme = if (it.protocol.name.equals("HTTP", ignoreCase = true)) "http" else "socks5h"
            "$scheme://${it.host}:${it.port}"
        }
    }

    suspend fun probeLinkedMedia(rawUrl: String): LinkedMediaInfo {
        val state = store.read()
        val proxyUrl = activeProxyUrlForDownloader(state)
        return mediaDownloader.probe(rawUrl, proxyUrl)
    }

    /**
     * Downloads video or audio from any yt-dlp-supported URL (1,750+ sites) or
     * direct media URL, then immediately uploads the resulting file to Blossom
     * and records it in the MEDIA library.
     */
    suspend fun downloadLinkedMediaAndUpload(
        request: LinkedMediaDownloadRequest,
        onStage: (LinkedMediaDownloadStage) -> Unit = {},
    ): DesktopBlossomBlob = withContext(Dispatchers.IO) {
        val state = store.read()
        val proxyUrl = activeProxyUrlForDownloader(state)
        val http = relayPublisher.buildClient(
            state.security.torRequired,
            state.security.customTorHost,
            state.security.customTorPort,
        )
        val downloaded = mediaDownloader.download(
            request = request,
            httpClient = http,
            proxyUrl = proxyUrl,
            onStage = onStage,
        )
        try {
            onStage(
                LinkedMediaDownloadStage.UploadingToBlossom(
                    filename = downloaded.displayName,
                    server = request.targetBlossomServer,
                ),
            )
            val blob = uploadFileToBlossom(downloaded.file, request.targetBlossomServer)
            onStage(
                LinkedMediaDownloadStage.Done(
                    blossomUrl = blob.url,
                    filename = blob.filename,
                    server = blob.server,
                ),
            )
            blob
        } finally {
            runCatching { downloaded.workDir.deleteRecursively() }
        }
    }

    suspend fun mirrorBlob(sha256: String, targetServerRaw: String): DesktopBlossomBlob {
        val state = store.read()
        val blob = state.mediaBlobs.firstOrNull { it.sha256.equals(sha256, ignoreCase = true) }
            ?: throw IllegalArgumentException("Blob $sha256 not found in library.")
        val target = BlossomServerUrl.normalize(targetServerRaw)
            ?: throw IllegalArgumentException("Invalid Blossom server URL: $targetServerRaw")
        val signer = ensureActiveSigner()
        val authHeader = BlossomAuth.header(
            signer = signer,
            type = BlossomAuth.TYPE_UPLOAD,
            alt = "Mirror ${blob.filename}",
            hash = blob.sha256,
            size = blob.sizeBytes.takeIf { it > 0L },
            servers = listOf(target),
        )
        val http = relayPublisher.buildClient(
            state.security.torRequired,
            state.security.customTorHost,
            state.security.customTorPort,
        )
        val res = relayPublisher.mirrorBlossomBlob(blob.url, target, authHeader, http)
        val mirrorUrl = res.url ?: BlossomServerUrl.blob(target, blob.sha256)
        val updated = blob.copy(mirrors = (blob.mirrors + mirrorUrl).distinct())
        store.update { s ->
            s.copy(mediaBlobs = s.mediaBlobs.map { if (it.sha256 == blob.sha256) updated else it })
        }
        return updated
    }

    suspend fun deleteBlob(sha256: String, removeFromServer: Boolean = false): Boolean {
        val state = store.read()
        val blob = state.mediaBlobs.firstOrNull { it.sha256.equals(sha256, ignoreCase = true) } ?: return false
        var remoteDeleted = false
        if (removeFromServer) {
            val signer = ensureActiveSigner()
            val authHeader = BlossomAuth.header(
                signer = signer,
                type = BlossomAuth.TYPE_DELETE,
                alt = "Delete ${blob.filename}",
                hash = blob.sha256,
                servers = listOf(blob.server),
            )
            val http = relayPublisher.buildClient(
                state.security.torRequired,
                state.security.customTorHost,
                state.security.customTorPort,
            )
            val ext = blob.filename.substringAfterLast('.', "").takeIf { it != blob.filename }.orEmpty()
            remoteDeleted = runCatching {
                BlossomClient(http).delete(blob.sha256, blob.server, authHeader, ext)
            }.getOrDefault(false)
        }
        store.update { s ->
            s.copy(mediaBlobs = s.mediaBlobs.filterNot { it.sha256.equals(sha256, ignoreCase = true) })
        }
        return !removeFromServer || remoteDeleted
    }

    suspend fun syncBlossomList(serverUrlRaw: String? = null): Int {
        val state = store.read()
        val signer = ensureActiveSigner()
        val server = BlossomServerUrl.normalize(serverUrlRaw ?: state.defaultBlossomServer)
            ?: throw IllegalArgumentException("Invalid Blossom server URL")
        val authHeader = BlossomAuth.header(
            signer = signer,
            type = BlossomAuth.TYPE_LIST,
            alt = "List blobs",
            servers = listOf(server),
        )
        val http = relayPublisher.buildClient(
            state.security.torRequired,
            state.security.customTorHost,
            state.security.customTorPort,
        )
        val remote = relayPublisher.listBlossomBlobs(server, signer.pubkey, authHeader, http)
        var added = 0
        store.update { s ->
            val existing = s.mediaBlobs.associateBy { it.sha256 }.toMutableMap()
            for (r in remote) {
                val sha = r.sha256?.lowercase()?.takeIf { it.isNotBlank() } ?: continue
                val url = r.url?.takeIf { it.isNotBlank() } ?: BlossomServerUrl.blob(server, sha)
                if (sha !in existing) {
                    val parsed = BlossomLinkParser.parse(url)
                    existing[sha] = DesktopBlossomBlob(
                        sha256 = sha,
                        url = url,
                        server = server,
                        filename = parsed?.suggestedName ?: "blossom-${sha.take(12)}",
                        mime = r.type?.takeIf { it.isNotBlank() } ?: parsed?.guessedMime ?: "application/octet-stream",
                        sizeBytes = r.size ?: 0L,
                        source = "SYNCED",
                    )
                    added++
                }
            }
            s.copy(mediaBlobs = existing.values.sortedByDescending { it.addedAtSec })
        }
        return added
    }

    fun addBridge(
        rawUrl: String,
        platformOverride: BridgePlatform? = null,
        includeSourceLink: Boolean = false,
        pollIntervalMinutes: Int = 60,
    ): DesktopBridgeRecord {
        val platform = platformOverride ?: SocialBridgeUrlNormalizer.detectPlatform(rawUrl)
            ?: throw IllegalArgumentException("Unsupported bridge URL. Supported: Facebook, Bluesky, Substack, MySpace, Telegram.")
        val canonical = SocialBridgeUrlNormalizer.normalize(platform, rawUrl)
            ?: throw IllegalArgumentException("Could not normalize ${platform.displayName} URL: $rawUrl")
        val handle = SocialBridgeUrlNormalizer.displayHandle(platform, canonical)

        val (privBytes, bridgePubHex) = Crypto.generateKeyPair()
        val privHex = privBytes.joinToString("") { "%02x".format(it) }
        try {
            vault.putPrivateKey(bridgePubHex, privHex)
        } finally {
            privBytes.fill(0)
        }

        val record = DesktopBridgeRecord(
            id = UUID.randomUUID().toString().take(12),
            platformId = platform.id,
            canonicalUrl = canonical,
            handle = handle,
            displayName = handle,
            nostrPubkeyHex = bridgePubHex,
            enabled = true,
            includeSourceLink = includeSourceLink,
            pollIntervalMinutes = pollIntervalMinutes.coerceIn(5, 1440),
        )
        store.update { s ->
            s.copy(bridges = listOf(record) + s.bridges.filterNot { it.canonicalUrl == canonical })
        }
        return record
    }

    fun toggleBridge(bridgeId: String, enabled: Boolean): DesktopAppStateData = store.update { s ->
        s.copy(bridges = s.bridges.map { if (it.id == bridgeId) it.copy(enabled = enabled) else it })
    }

    fun removeBridge(bridgeId: String): DesktopAppStateData {
        val target = store.read().bridges.firstOrNull { it.id == bridgeId }
        if (target != null) vault.removePrivateKey(target.nostrPubkeyHex)
        return store.update { s -> s.copy(bridges = s.bridges.filterNot { it.id == bridgeId }) }
    }

    suspend fun syncBridgeNow(bridgeId: String): BridgeSyncSummary {
        val state = store.read()
        val bridge = state.bridges.firstOrNull { it.id == bridgeId }
            ?: throw IllegalArgumentException("Bridge not found: $bridgeId")
        val nowSec = System.currentTimeMillis() / 1000L

        // A bridge restored from an older vault can name a platform this build no
        // longer supports (Mastodon). Report it rather than fetching with the
        // Facebook fallback that `fromId` would hand back.
        if (BridgePlatform.isRetired(bridge.platformId)) {
            val message =
                "${BridgePlatform.displayNameForId(bridge.platformId)} support was removed. " +
                    "Delete this bridge and add a supported platform."
            store.update { s ->
                s.copy(
                    bridges = s.bridges.map {
                        if (it.id == bridgeId) it.copy(lastSyncSec = nowSec, lastStatus = "Error: $message") else it
                    },
                )
            }
            return BridgeSyncSummary(bridgeId, bridge.platform, 0, 0, 0, error = message)
        }

        relayPublisher.buildClient(
            state.security.torRequired,
            state.security.customTorHost,
            state.security.customTorPort,
        )

        val profileData = try {
            fetchBridgeOverride?.invoke(bridge.platform, bridge.canonicalUrl)
                ?: bridgeFetcher.fetch(bridge.platform, bridge.canonicalUrl, enrichProfile = bridge.lastSyncSec == null)
        } catch (e: Exception) {
            val err = e.message ?: e.javaClass.simpleName
            store.update { s ->
                s.copy(
                    bridges = s.bridges.map {
                        if (it.id == bridgeId) it.copy(lastSyncSec = nowSec, lastStatus = "Error: $err") else it
                    },
                )
            }
            return BridgeSyncSummary(bridgeId, bridge.platform, 0, 0, 0, error = err)
        }

        val knownFingerprints = bridge.bridgedPosts.map { it.fingerprint }.toMutableSet()
        val newRecords = mutableListOf<DesktopBridgedPostRecord>()
        var skipped = 0
        var published = 0
        val signer = DesktopLocalKeySigner(bridge.nostrPubkeyHex, vault)

        for (post in profileData.posts.sortedBy { it.createdAtSec }) {
            if (post.fingerprint in knownFingerprints) {
                skipped++
                continue
            }

            val uploadedMedia = mutableListOf<UploadedBridgeMedia>()
            if (fetchBridgeOverride == null && post.imageUrls.isNotEmpty() && state.blossomServers.isNotEmpty()) {
                val stagingDir = File(storagePaths.cacheDir, "bridge-staging").apply { mkdirs() }
                for (imgUrl in post.imageUrls.take(4)) {
                    runCatching {
                        val tmpFile = bridgeFetcher.downloadImageToFile(imgUrl, stagingDir)
                        try {
                            val blob = uploadFileToBlossom(tmpFile)
                            uploadedMedia += UploadedBridgeMedia(blob.url, blob.sha256, blob.mime, blob.sizeBytes)
                        } finally {
                            tmpFile.delete()
                        }
                    }
                }
            }

            // Substack essays go out as NIP-23 articles, everything else as kind-1
            // notes — the same routing the Android bridge manager uses.
            val unsigned = if (post.isLongForm || bridge.platform.isLongForm) {
                FacebookBridgeNoteBuilder.buildLongFormNote(
                    pubkey = bridge.nostrPubkeyHex,
                    post = post,
                    uploadedMedia = uploadedMedia,
                    includeSourceLink = bridge.includeSourceLink,
                    nowSec = nowSec,
                )
            } else {
                FacebookBridgeNoteBuilder.buildNote(
                    pubkey = bridge.nostrPubkeyHex,
                    post = post,
                    uploadedMedia = uploadedMedia,
                    includeSourceLink = bridge.includeSourceLink,
                    nowSec = nowSec,
                )
            }
            if (unsigned.content.isBlank()) continue

            val signed = signer.signEvent(unsigned).getOrThrow()
            val report = publishEvent(signed, state)
            if (report.succeeded) {
                published++
                knownFingerprints += post.fingerprint
                newRecords += DesktopBridgedPostRecord(
                    fingerprint = post.fingerprint,
                    nostrEventId = signed.id,
                    sourceCreatedAtSec = post.createdAtSec,
                    syncedAtSec = nowSec,
                    textPreview = post.text.take(120),
                    mediaCount = uploadedMedia.size,
                    permalinkUrl = post.permalinkUrl,
                )
            }
        }

        val statusMsg = "Synced ${profileData.posts.size} fetched · $published published · $skipped skipped"
        store.update { s ->
            s.copy(
                bridges = s.bridges.map {
                    if (it.id == bridgeId) {
                        it.copy(
                            displayName = profileData.name.ifBlank { it.displayName },
                            bio = profileData.bio.ifBlank { it.bio },
                            lastSyncSec = nowSec,
                            lastStatus = statusMsg,
                            bridgedPosts = (it.bridgedPosts + newRecords).takeLast(500),
                        )
                    } else it
                },
            )
        }
        return BridgeSyncSummary(bridgeId, bridge.platform, profileData.posts.size, published, skipped)
    }

    fun exportBridgeBackup(bridgeId: String, passphrase: String): ByteArray {
        val state = store.read()
        val bridge = state.bridges.firstOrNull { it.id == bridgeId }
            ?: throw IllegalArgumentException("Bridge not found: $bridgeId")
        val privHex = vault.getPrivateKey(bridge.nostrPubkeyHex)
            ?: throw IllegalStateException("Bridge private key missing from vault.")
        val payload = FacebookBridgeBackupPayload(
            exportedAt = System.currentTimeMillis() / 1000L,
            account = ExportedBridgeAccount(bridge.nostrPubkeyHex, privHex, bridge.displayName, relays = state.relays),
            bridge = ExportedBridgeConfig(
                platform = bridge.platform.id,
                fbUrl = bridge.canonicalUrl,
                fbName = bridge.displayName,
                fbBio = bridge.bio,
                nostrPubkey = bridge.nostrPubkeyHex,
                syncIntervalMinutes = bridge.pollIntervalMinutes,
                enabled = bridge.enabled,
                includeSourceLink = bridge.includeSourceLink,
                createdAt = bridge.createdAtSec,
                lastSyncAt = bridge.lastSyncSec,
                lastStatus = bridge.lastStatus,
                syncedPostCount = bridge.syncedPostCount,
            ),
            bridgedPosts = bridge.bridgedPosts.map { p ->
                ExportedBridgedPost(p.fingerprint, p.sourceCreatedAtSec, p.nostrEventId, p.textPreview, p.mediaCount, p.syncedAtSec, p.permalinkUrl)
            },
        )
        return FacebookBridgeBackupCrypto.encrypt(payload, passphrase)
    }

    fun importBridgeBackup(encryptedBytes: ByteArray, passphrase: String): DesktopBridgeRecord {
        val payload = FacebookBridgeBackupCrypto.decrypt(encryptedBytes, passphrase)
        vault.putPrivateKey(payload.account.pubkey, payload.account.privkeyHex)
        val platform = BridgePlatform.fromId(payload.bridge.platform)
        val record = DesktopBridgeRecord(
            id = UUID.randomUUID().toString().take(12),
            platformId = platform.id,
            canonicalUrl = payload.bridge.fbUrl,
            handle = SocialBridgeUrlNormalizer.displayHandle(platform, payload.bridge.fbUrl),
            displayName = payload.bridge.fbName,
            bio = payload.bridge.fbBio,
            nostrPubkeyHex = payload.account.pubkey,
            enabled = payload.bridge.enabled,
            includeSourceLink = payload.bridge.includeSourceLink,
            pollIntervalMinutes = payload.bridge.syncIntervalMinutes,
            createdAtSec = payload.bridge.createdAt,
            lastSyncSec = payload.bridge.lastSyncAt,
            lastStatus = "Restored from encrypted backup (${payload.bridgedPosts.size} posts preserved)",
            bridgedPosts = payload.bridgedPosts.map { p ->
                DesktopBridgedPostRecord(p.postFingerprint, p.nostrEventId, p.fbCreatedAt, p.syncedAt, p.textPreview, p.mediaCount, p.permalinkUrl)
            },
        )
        store.update { s ->
            s.copy(bridges = listOf(record) + s.bridges.filterNot { it.canonicalUrl == record.canonicalUrl })
        }
        return record
    }

    fun composeScheduledNote(
        content: String,
        mediaUrls: List<String> = emptyList(),
        contentWarning: String = "",
        extraHashtags: List<String> = emptyList(),
        pollEnabled: Boolean = false,
        pollOptions: List<String> = emptyList(),
        pollMultiple: Boolean = false,
        scheduledForSec: Long = (System.currentTimeMillis() / 1000L) + 3600L,
        isDms: Boolean = false,
    ): DesktopScheduledNoteRecord {
        val cleanedContent = content.trim()
        val cleanedMedia = mediaUrls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(cleanedContent.isNotEmpty() || cleanedMedia.isNotEmpty()) { "Note needs text or at least one media link." }
        val authorPub = ensureActiveSigner().pubkey
        val record = DesktopScheduledNoteRecord(
            id = UUID.randomUUID().toString().take(12),
            authorPubkeyHex = authorPub,
            content = cleanedContent,
            mediaUrls = cleanedMedia,
            contentWarning = contentWarning.trim(),
            extraHashtags = extraHashtags.map { it.trim().trimStart('#').lowercase() }.filter { it.isNotEmpty() }.distinct(),
            pollEnabled = pollEnabled,
            pollOptions = pollOptions.map { it.trim() }.filter { it.isNotEmpty() },
            pollMultiple = pollMultiple,
            scheduledForSec = if (isDms) 0L else scheduledForSec,
            isDms = isDms,
            status = DesktopScheduledNoteRecord.STATUS_PENDING,
        )
        store.update { s -> s.copy(scheduledNotes = listOf(record) + s.scheduledNotes) }
        return record
    }

    fun cancelScheduledNote(noteId: String): DesktopAppStateData = store.update { s ->
        s.copy(
            scheduledNotes = s.scheduledNotes.map {
                if (it.id == noteId && it.status == DesktopScheduledNoteRecord.STATUS_PENDING) it.copy(status = DesktopScheduledNoteRecord.STATUS_CANCELLED)
                else it
            },
        )
    }

    fun deleteScheduledNote(noteId: String): DesktopAppStateData = store.update { s ->
        s.copy(scheduledNotes = s.scheduledNotes.filterNot { it.id == noteId })
    }

    fun armDeadManSwitch(
        enabled: Boolean,
        intervalHours: Int = store.read().deadManSwitch.intervalHours,
        hidden: Boolean = store.read().deadManSwitch.hidden,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): DesktopDeadManSwitchConfig = store.update { s ->
        s.copy(
            deadManSwitch = s.deadManSwitch.copy(
                enabled = enabled,
                intervalHours = intervalHours.coerceIn(1, 24 * 365),
                hidden = hidden,
                lastCheckInSec = nowSec,
            ),
        )
    }.deadManSwitch

    fun checkInDeadManSwitch(nowSec: Long = System.currentTimeMillis() / 1000L): DesktopDeadManSwitchConfig =
        store.update { s -> s.copy(deadManSwitch = s.deadManSwitch.copy(lastCheckInSec = nowSec)) }.deadManSwitch

    fun buildUnsignedEventForNote(
        note: DesktopScheduledNoteRecord,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): UnsignedEvent {
        val bodyParts = mutableListOf<String>()
        if (note.content.isNotBlank()) bodyParts += note.content.trim()
        val extraMedia = note.mediaUrls.filterNot { url -> note.content.contains(url) }
        if (extraMedia.isNotEmpty()) bodyParts += extraMedia.joinToString("\n")
        val fullContent = bodyParts.joinToString("\n\n").trim()

        val tags = mutableListOf<JsonArray>()
        val isPoll = note.pollEnabled && note.pollOptions.size >= 2
        if (isPoll) {
            note.pollOptions.forEachIndexed { idx, opt ->
                tags += JsonArray(listOf(JsonPrimitive("option"), JsonPrimitive("opt_${idx + 1}"), JsonPrimitive(opt)))
            }
            val pollType = if (note.pollMultiple) Nip88.PollType.MULTIPLECHOICE else Nip88.PollType.SINGLECHOICE
            tags += JsonArray(listOf(JsonPrimitive("polltype"), JsonPrimitive(pollType.name.lowercase())))
        }
        if (note.contentWarning.isNotBlank()) {
            tags += JsonArray(listOf(JsonPrimitive("content-warning"), JsonPrimitive(note.contentWarning)))
        }
        val stateBlobs = store.read().mediaBlobs.associateBy { it.url }
        for (url in note.mediaUrls) {
            val blob = stateBlobs[url]
            val parsed = BlossomLinkParser.parse(url)
            val fields = mutableListOf("imeta", "url $url")
            val mime = blob?.mime ?: parsed?.guessedMime
            if (!mime.isNullOrBlank()) fields += "m $mime"
            val sha = blob?.sha256 ?: parsed?.sha256
            if (!sha.isNullOrBlank()) fields += "x $sha"
            if (blob != null && blob.sizeBytes > 0L) fields += "size ${blob.sizeBytes}"
            tags += JsonArray(fields.map { JsonPrimitive(it) })
        }
        val seenTags = LinkedHashSet<String>()
        HASHTAG_REGEX.findAll(fullContent).forEach { seenTags += it.groupValues[1].lowercase() }
        note.extraHashtags.forEach { t -> if (t.isNotBlank()) seenTags += t.lowercase() }
        seenTags.forEach { t -> tags += JsonArray(listOf(JsonPrimitive("t"), JsonPrimitive(t))) }

        return UnsignedEvent(
            pubkey = note.authorPubkeyHex,
            createdAt = nowSec,
            kind = if (isPoll) EventKind.POLL else EventKind.TEXT_NOTE,
            tags = tags,
            content = fullContent,
        )
    }

    suspend fun publishScheduledNoteNow(
        noteId: String,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): DesktopPublishReport {
        val state = store.read()
        val note = state.scheduledNotes.firstOrNull { it.id == noteId }
            ?: throw IllegalArgumentException("Scheduled note not found: $noteId")
        val signer = if (vault.getPrivateKey(note.authorPubkeyHex) != null) {
            DesktopLocalKeySigner(note.authorPubkeyHex, vault)
        } else {
            ensureActiveSigner()
        }
        val unsigned = buildUnsignedEventForNote(note.copy(authorPubkeyHex = signer.pubkey), nowSec)
        val signed = signer.signEvent(unsigned).getOrThrow()
        val report = publishEvent(signed, state)
        store.update { s ->
            s.copy(
                scheduledNotes = s.scheduledNotes.map {
                    if (it.id == noteId) {
                        if (report.succeeded) it.copy(status = DesktopScheduledNoteRecord.STATUS_PUBLISHED, publishedEventId = signed.id, lastError = null)
                        else it.copy(status = DesktopScheduledNoteRecord.STATUS_FAILED, lastError = "No relay accepted (${report.rejectedRelays.size} rejected, ${report.failedRelays.size} failed)")
                    } else it
                },
            )
        }
        return report
    }

    suspend fun processDueWork(
        nowSec: Long = System.currentTimeMillis() / 1000L,
        syncDueBridges: Boolean = true,
    ): DueWorkSummary {
        val state = store.read()
        var pubScheduled = 0
        var failScheduled = 0

        val dueRegular = state.scheduledNotes.filter {
            !it.isDms && it.status == DesktopScheduledNoteRecord.STATUS_PENDING && it.scheduledForSec in 1L..nowSec
        }
        for (note in dueRegular) {
            val rep = runCatching { publishScheduledNoteNow(note.id, nowSec) }.getOrNull()
            if (rep?.succeeded == true) pubScheduled++ else failScheduled++
        }

        var triggeredDms = false
        var pubDms = 0
        if (state.deadManSwitch.isExpired(nowSec)) {
            triggeredDms = true
            val dmsNotes = state.scheduledNotes.filter { it.isDms && it.status == DesktopScheduledNoteRecord.STATUS_PENDING }
            for (note in dmsNotes) {
                val rep = runCatching { publishScheduledNoteNow(note.id, nowSec) }.getOrNull()
                if (rep?.succeeded == true) pubDms++
            }
            store.update { s -> s.copy(deadManSwitch = s.deadManSwitch.copy(enabled = false, lastTriggeredSec = nowSec)) }
        }

        var syncedBridges = 0
        if (syncDueBridges) {
            val currentBridges = store.read().bridges.filter { b ->
                b.enabled && (b.lastSyncSec == null || (nowSec - b.lastSyncSec) >= b.pollIntervalMinutes * 60L)
            }
            for (b in currentBridges) {
                val res = runCatching { syncBridgeNow(b.id) }.getOrNull()
                if (res != null && res.error == null) syncedBridges++
            }
        }
        return DueWorkSummary(pubScheduled, failScheduled, triggeredDms, pubDms, syncedBridges)
    }

    fun startBackgroundLoops(intervalMs: Long = 30_000L) {
        scheduler.schedulePeriodic(
            jobId = "tpost-due-work-loop",
            initialDelayMs = 5_000L,
            intervalMs = intervalMs.coerceAtLeast(5_000L),
        ) { runCatching { processDueWork() } }
    }

    fun addRelay(rawUrl: String): DesktopAppStateData {
        val normalized = RelayPool.normalize(rawUrl)
        require(RelayPool.isValidRelayUrl(normalized)) { "Invalid relay URL: $rawUrl" }
        return store.update { s -> s.copy(relays = (s.relays + normalized).distinct()) }
    }

    fun removeRelay(url: String): DesktopAppStateData = store.update { s -> s.copy(relays = s.relays.filterNot { it == url }) }

    fun resetRelays(): DesktopAppStateData = store.update { s -> s.copy(relays = Tunables.NEW_INSTALL_RELAYS) }

    fun addBlossomServer(rawUrl: String): DesktopAppStateData {
        val normalized = BlossomServerUrl.normalize(rawUrl) ?: throw IllegalArgumentException("Invalid Blossom server URL: $rawUrl")
        return store.update { s ->
            val next = (s.blossomServers + normalized).distinct()
            s.copy(blossomServers = next, defaultBlossomServer = s.defaultBlossomServer.ifBlank { normalized })
        }
    }

    fun removeBlossomServer(url: String): DesktopAppStateData = store.update { s ->
        val next = s.blossomServers.filterNot { it == url }
        val nextDefault = if (s.defaultBlossomServer == url) next.firstOrNull().orEmpty() else s.defaultBlossomServer
        s.copy(blossomServers = next, defaultBlossomServer = nextDefault)
    }

    fun setDefaultBlossomServer(url: String): DesktopAppStateData {
        val normalized = BlossomServerUrl.normalize(url) ?: throw IllegalArgumentException("Invalid Blossom server URL: $url")
        return store.update { s ->
            s.copy(blossomServers = (listOf(normalized) + s.blossomServers).distinct(), defaultBlossomServer = normalized)
        }
    }

    suspend fun publishBlossomServerList(): DesktopPublishReport {
        val state = store.read()
        val signer = ensureActiveSigner()
        val tags = state.blossomServers.map { s -> JsonArray(listOf(JsonPrimitive("server"), JsonPrimitive(s))) }
        val unsigned = UnsignedEvent(signer.pubkey, System.currentTimeMillis() / 1000L, KIND_BLOSSOM_SERVERS, tags, "")
        val signed = signer.signEvent(unsigned).getOrThrow()
        return publishEvent(signed, state)
    }

    fun setTorConfig(torRequired: Boolean, customHost: String = "127.0.0.1", customPort: Int = 9050): DesktopSecurityConfig {
        val updated = store.update { s ->
            s.copy(
                security = s.security.copy(
                    torRequired = torRequired,
                    customTorHost = customHost.trim().ifEmpty { "127.0.0.1" },
                    customTorPort = customPort.takeIf { it in 1..65535 } ?: 9050,
                ),
            )
        }.security
        relayPublisher.buildClient(updated.torRequired, updated.customTorHost, updated.customTorPort)
        return updated
    }

    fun detectTor(): TorProxyEndpoint? = torProvider.detectLocalTor(timeoutMs = 250)

    fun setPin(pin: String): DesktopSecurityConfig {
        val clean = pin.trim()
        require(clean.length >= 4) { "PIN must be at least 4 characters." }
        return store.update { s -> s.copy(security = s.security.copy(pinHash = PinHasher.hash(clean))) }.security
    }

    fun verifyPin(pin: String): Boolean {
        val stored = store.read().security.pinHash ?: return true
        return PinHasher.verify(pin.trim(), stored)
    }

    fun clearPin(): DesktopSecurityConfig =
        store.update { s -> s.copy(security = s.security.copy(pinHash = null)) }.security

    fun upsertDecoyNote(id: String? = null, title: String, body: String): DesktopDecoyNote {
        val note = DesktopDecoyNote(
            id = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().take(10),
            title = title.trim().ifEmpty { "Untitled note" },
            body = body,
            updatedAtSec = System.currentTimeMillis() / 1000L,
        )
        store.update { s ->
            val rest = s.security.decoyNotes.filterNot { it.id == note.id }
            s.copy(security = s.security.copy(decoyNotes = listOf(note) + rest))
        }
        return note
    }

    fun deleteDecoyNote(id: String): DesktopAppStateData = store.update { s ->
        s.copy(security = s.security.copy(decoyNotes = s.security.decoyNotes.filterNot { it.id == id }))
    }

    fun duressWipeAll() {
        scheduler.activeJobIds().forEach { scheduler.cancel(it) }
        vault.wipeAll()
        store.wipeAll()
    }

    private suspend fun publishEvent(event: Event, state: DesktopAppStateData): DesktopPublishReport {
        publishOverride?.let { return it(event, state.relays) }
        return relayPublisher.publish(
            event = event,
            relayUrls = state.relays,
            torRequired = state.security.torRequired,
            customTorHost = state.security.customTorHost,
            customTorPort = state.security.customTorPort,
        )
    }

    override fun close() {
        scheduler.shutdown()
    }

    companion object {
        const val KIND_BLOSSOM_SERVERS = 10063
        private val HASHTAG_REGEX = Regex("""(?<![A-Za-z0-9_])#([A-Za-z0-9_]{1,64})""")
    }
}
