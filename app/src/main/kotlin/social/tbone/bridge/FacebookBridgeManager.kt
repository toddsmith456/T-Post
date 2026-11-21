package social.tbone.bridge

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import social.tbone.Tunables
import social.tbone.account.Account
import social.tbone.account.AccountRepository
import social.tbone.account.SignerType
import social.tbone.account.signer.LocalKeySigner
import social.tbone.account.signer.NostrSigner
import social.tbone.account.signer.NostrSignerFactory
import social.tbone.db.BlossomBlobDao
import social.tbone.db.BlossomBlobEntity
import social.tbone.db.FacebookBridgeDao
import social.tbone.db.FacebookBridgeEntity
import social.tbone.db.FacebookBridgedPostEntity
import social.tbone.media.MediaProcessor
import social.tbone.media.blossom.BlossomClient
import social.tbone.media.blossom.BlossomServerUrl
import social.tbone.media.blossom.BlossomUploader
import social.tbone.nostr.EventKind
import social.tbone.nostr.NostrJson
import social.tbone.nostr.ProfileContent
import social.tbone.nostr.UnsignedEvent
import social.tbone.profile.ProfileRepository
import social.tbone.settings.AppSettings
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * End-to-end manager for Facebook-to-Nostr bridges.
 *
 * Responsibilities:
 *  - Creating a bridge: scrapes the Facebook profile, generates a dedicated
 *    local-key Nostr account (without switching away from the user's current
 *    account), downloads & uploads the profile picture (+ cover banner) via
 *    Blossom, publishes kind-0 profile metadata to Nostr relays, records the
 *    initial baseline (or optionally backfills recent posts), and schedules the
 *    periodic [android.app.AlarmManager] wakeup.
 *  - Syncing a bridge: serializes per bridge via a [Mutex], fetches latest
 *    posts, diffs against `fb_bridged_posts`, downloads each post's images,
 *    strips EXIF / compresses via [MediaProcessor], uploads to Blossom,
 *    publishes kind-1 notes with NIP-92 `imeta` tags via [BridgeRelayPublisher],
 *    and schedules the next wakeup alarm.
 */
@Singleton
class FacebookBridgeManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: FacebookBridgeDao,
    private val blossomBlobDao: BlossomBlobDao,
    private val accountRepository: AccountRepository,
    private val signerFactory: NostrSignerFactory,
    private val blossomUploader: BlossomUploader,
    private val profileRepository: ProfileRepository,
    private val fetcher: FacebookProfileFetcher,
    private val relayPublisher: BridgeRelayPublisher,
    private val alarmScheduler: FacebookBridgeAlarmScheduler,
    private val appSettings: AppSettings,
) {

    private val syncLocks = ConcurrentHashMap<Long, Mutex>()

    fun observeBridges(): Flow<List<FacebookBridgeEntity>> = dao.observeAll()

    fun observePublishedPosts(bridgeId: Long, limit: Int = 20): Flow<List<FacebookBridgedPostEntity>> =
        dao.observePublishedPosts(bridgeId, limit)

    fun canScheduleExactAlarms(): Boolean = alarmScheduler.canScheduleExactAlarms()

    /**
     * Creates a new Facebook bridge, generates its dedicated mirrored Nostr
     * account, uploads avatar/banner to Blossom, publishes kind-0 metadata,
     * handles the initial post backfill/baseline, and starts the alarm schedule.
     */
    suspend fun createBridge(
        rawProfileInput: String,
        syncIntervalMinutes: Int,
        initialBackfill: BridgeInitialBackfill = BridgeInitialBackfill.FUTURE_ONLY,
        includeSourceLink: Boolean = false,
        onStep: (BridgeCreationStep) -> Unit = {},
    ): FacebookBridgeEntity = withContext(Dispatchers.IO) {
        val canonicalUrl = FacebookUrlNormalizer.normalize(rawProfileInput)
            ?: throw IllegalArgumentException(
                "Enter a valid Facebook profile URL or username (for example: NASA or facebook.com/NASA).",
            )

        val existing = dao.getByFbUrl(canonicalUrl)
        if (existing != null) {
            throw IllegalStateException("A bridge for ${existing.fbName} already exists.")
        }

        val interval = syncIntervalMinutes.coerceAtLeast(FacebookBridgeAlarmScheduler.MIN_INTERVAL_MINUTES)

        // 1. Fetch profile metadata + initial timeline posts from Facebook.
        onStep(BridgeCreationStep.FETCHING_PROFILE)
        val profile = fetcher.fetch(canonicalUrl, enrichProfile = true)

        // 2. Generate a dedicated local secp256k1 account for this bridge.
        val (localSigner, encryptedPrivkey) = LocalKeySigner.generate()
        val relays = resolveRelaysForNewBridge()

        // 3. Download and upload profile picture (and cover banner) to Blossom.
        onStep(BridgeCreationStep.UPLOADING_AVATAR)
        val nostrAvatarUrl = profile.avatarUrl?.let { url ->
            runCatching {
                uploadRemoteImageToBlossom(
                    imageUrl = url,
                    signer = localSigner,
                    maxBytes = MediaProcessor.AVATAR_MAX_BYTES,
                    alt = "Profile picture for ${profile.name}",
                    prefix = "fb-avatar",
                ).url
            }.onFailure {
                Timber.w(it, "fb-bridge: avatar Blossom upload failed for %s", profile.name)
            }.getOrNull()
        }

        val nostrBannerUrl = profile.bannerUrl?.let { url ->
            runCatching {
                uploadRemoteImageToBlossom(
                    imageUrl = url,
                    signer = localSigner,
                    maxBytes = MediaProcessor.AVATAR_MAX_BYTES,
                    alt = "Profile banner for ${profile.name}",
                    prefix = "fb-banner",
                ).url
            }.onFailure {
                Timber.w(it, "fb-bridge: banner Blossom upload failed for %s", profile.name)
            }.getOrNull()
        }

        // 4. Register the new account in AccountRepository (keep current active account!)
        //    and publish kind-0 profile metadata to Nostr relays.
        onStep(BridgeCreationStep.CREATING_ACCOUNT)
        val account = Account(
            pubkey = localSigner.pubkey,
            displayName = profile.name,
            pictureUrl = nostrAvatarUrl,
            signerType = SignerType.LOCAL_KEY,
            relays = relays,
            relayListConfigured = true,
        )
        accountRepository.addAccount(
            account = account,
            encryptedPrivkey = encryptedPrivkey,
            makeActive = false,
        )

        val signer = signerFactory.forPubkey(localSigner.pubkey) ?: localSigner
        val metadataReport = publishProfileMetadata(
            signer = signer,
            name = profile.name,
            bio = profile.bio,
            pictureUrl = nostrAvatarUrl,
            bannerUrl = nostrBannerUrl,
            website = profile.canonicalUrl,
            relays = relays,
        )

        // 5. Persist the bridge entity.
        onStep(BridgeCreationStep.INITIAL_SYNC)
        val now = System.currentTimeMillis()
        val initialEntity = FacebookBridgeEntity(
            fbUrl = profile.canonicalUrl,
            fbPageId = profile.pageId,
            fbName = profile.name,
            fbBio = profile.bio,
            fbAvatarUrl = profile.avatarUrl,
            nostrPubkey = localSigner.pubkey,
            nostrAvatarUrl = nostrAvatarUrl,
            nostrBannerUrl = nostrBannerUrl,
            syncIntervalMinutes = interval,
            enabled = true,
            includeSourceLink = includeSourceLink,
            createdAt = now,
            lastSyncAt = now,
            lastStatus = if (metadataReport.succeeded) "profile created" else "profile saved locally (relay retry pending)",
        )
        val bridgeId = dao.insert(initialEntity)
        var bridge = initialEntity.copy(id = bridgeId)

        // 6. Handle initial posts: either backfill N newest posts or mark baseline seen.
        val sortedNewestFirst = profile.posts.sortedByDescending { it.createdAtSec }
        val toPublish = sortedNewestFirst.take(initialBackfill.limit).sortedBy { it.createdAtSec }
        val toBaseline = sortedNewestFirst.drop(initialBackfill.limit)

        for (post in toBaseline) {
            dao.insertPost(
                FacebookBridgedPostEntity(
                    bridgeId = bridgeId,
                    postFingerprint = post.fingerprint,
                    fbCreatedAt = post.createdAtSec,
                    nostrEventId = "",
                    textPreview = previewOf(post),
                    mediaCount = post.imageUrls.size,
                    syncedAt = now,
                ),
            )
        }

        var publishedCount = 0
        var uploadedImages = 0
        var publishError: String? = null
        for (post in toPublish) {
            runCatching {
                val (eventId, mediaCount) = publishPostToNostr(
                    bridge = bridge,
                    post = post,
                    signer = signer,
                    relays = relays,
                )
                dao.insertPost(
                    FacebookBridgedPostEntity(
                        bridgeId = bridgeId,
                        postFingerprint = post.fingerprint,
                        fbCreatedAt = post.createdAtSec,
                        nostrEventId = eventId,
                        textPreview = previewOf(post),
                        mediaCount = mediaCount,
                        syncedAt = System.currentTimeMillis(),
                    ),
                )
                publishedCount++
                uploadedImages += mediaCount
            }.onFailure { e ->
                Timber.w(e, "fb-bridge: initial backfill post failed for bridge=%d", bridgeId)
                publishError = e.message ?: "initial post publish failed"
            }
        }

        // 7. Schedule AlarmManager wakeup.
        val nextSyncAt = alarmScheduler.schedule(bridge)
        val statusSummary = when {
            publishError != null && publishedCount == 0 -> "created · initial post failed"
            publishedCount > 0 -> "created · $publishedCount post${if (publishedCount == 1) "" else "s"} bridged"
            else -> "ready · watching for new posts"
        }

        bridge = bridge.copy(
            nextSyncAt = nextSyncAt,
            syncedPostCount = publishedCount,
            lastStatus = statusSummary,
            lastError = publishError,
        )
        dao.update(bridge)
        Timber.i(
            "fb-bridge: created bridge=%d (%s) pubkey=%s interval=%dm backfill=%d/%d",
            bridge.id,
            bridge.fbName,
            bridge.nostrPubkey.take(10),
            interval,
            publishedCount,
            toPublish.size,
        )
        bridge
    }

    /**
     * Checks one bridge for new Facebook posts, downloads & uploads post images
     * to Blossom, publishes new kind-1 notes to Nostr, and schedules the next
     * wakeup alarm.
     */
    suspend fun syncBridge(
        bridgeId: Long,
        rescheduleAfter: Boolean = true,
    ): BridgeSyncResult = withContext(Dispatchers.IO) {
        val lock = syncLocks.computeIfAbsent(bridgeId) { Mutex() }
        lock.withLock {
            val bridge = dao.getById(bridgeId)
                ?: return@withLock BridgeSyncResult(bridgeId = bridgeId, error = "Bridge no longer exists")

            var updated = bridge
            try {
                val signer = signerFactory.forPubkey(bridge.nostrPubkey)
                    ?: error("Bridge Nostr key missing — recreate the bridge")
                val account = accountRepository.getAccount(bridge.nostrPubkey)
                val relays = account?.effectiveRelays()?.ifEmpty { Tunables.NEW_INSTALL_RELAYS }
                    ?: Tunables.NEW_INSTALL_RELAYS

                val fetched = fetcher.fetch(bridge.fbUrl, enrichProfile = false)
                val processed = dao.getProcessedFingerprints(bridge.id).toHashSet()

                val newPosts = fetched.posts
                    .filter { it.hasPublishableContent && it.fingerprint !in processed }
                    .sortedBy { it.createdAtSec } // oldest first so feed chronology stays natural

                var publishedCount = 0
                var mediaUploaded = 0
                var firstFailure: String? = null

                for (post in newPosts) {
                    try {
                        val (eventId, mediaCount) = publishPostToNostr(
                            bridge = bridge,
                            post = post,
                            signer = signer,
                            relays = relays,
                        )
                        dao.insertPost(
                            FacebookBridgedPostEntity(
                                bridgeId = bridge.id,
                                postFingerprint = post.fingerprint,
                                fbCreatedAt = post.createdAtSec,
                                nostrEventId = eventId,
                                textPreview = previewOf(post),
                                mediaCount = mediaCount,
                                syncedAt = System.currentTimeMillis(),
                            ),
                        )
                        publishedCount++
                        mediaUploaded += mediaCount
                    } catch (e: Exception) {
                        Timber.w(e, "fb-bridge: failed publishing post %s for bridge=%d", post.fingerprint, bridge.id)
                        if (firstFailure == null) firstFailure = e.message ?: "Publish failed"
                    }
                }

                val now = System.currentTimeMillis()
                val totalSynced = dao.countPublishedPosts(bridge.id)
                val nextSyncAt = if (rescheduleAfter && bridge.enabled) {
                    alarmScheduler.schedule(bridge)
                } else {
                    bridge.nextSyncAt
                }

                val statusText = when {
                    publishedCount > 0 && firstFailure == null ->
                        "synced $publishedCount new post${if (publishedCount == 1) "" else "s"}" +
                            if (mediaUploaded > 0) " ($mediaUploaded photo${if (mediaUploaded == 1) "" else "s"})" else ""
                    publishedCount > 0 && firstFailure != null ->
                        "synced $publishedCount, some failed"
                    firstFailure != null -> "sync failed"
                    else -> "up to date"
                }

                updated = bridge.copy(
                    fbPageId = fetched.pageId ?: bridge.fbPageId,
                    lastSyncAt = now,
                    nextSyncAt = nextSyncAt,
                    lastStatus = statusText,
                    lastError = firstFailure,
                    syncedPostCount = totalSynced,
                )
                dao.update(updated)

                BridgeSyncResult(
                    bridgeId = bridge.id,
                    postsPublished = publishedCount,
                    mediaUploaded = mediaUploaded,
                    totalFetched = fetched.posts.size,
                    error = firstFailure,
                )
            } catch (e: Exception) {
                Timber.w(e, "fb-bridge: sync failed for bridge=%d", bridgeId)
                val now = System.currentTimeMillis()
                val nextSyncAt = if (rescheduleAfter && bridge.enabled) {
                    alarmScheduler.schedule(bridge)
                } else {
                    bridge.nextSyncAt
                }
                val errMsg = e.message?.take(160) ?: "Sync failed"
                updated = bridge.copy(
                    lastSyncAt = now,
                    nextSyncAt = nextSyncAt,
                    lastStatus = "sync failed",
                    lastError = errMsg,
                )
                dao.update(updated)
                BridgeSyncResult(bridgeId = bridgeId, error = errMsg)
            }
        }
    }

    /**
     * Re-fetches the Facebook profile's name, bio, avatar, and banner, uploads
     * fresh images to Blossom, and publishes an updated kind-0 metadata event.
     */
    suspend fun refreshBridgeProfile(bridgeId: Long): FacebookBridgeEntity = withContext(Dispatchers.IO) {
        val bridge = dao.getById(bridgeId) ?: error("Bridge not found")
        val signer = signerFactory.forPubkey(bridge.nostrPubkey)
            ?: error("Bridge Nostr key missing")
        val account = accountRepository.getAccount(bridge.nostrPubkey)
        val relays = account?.effectiveRelays()?.ifEmpty { Tunables.NEW_INSTALL_RELAYS }
            ?: Tunables.NEW_INSTALL_RELAYS

        val profile = fetcher.fetch(bridge.fbUrl, enrichProfile = true)

        val avatarUrl = profile.avatarUrl?.let { url ->
            runCatching {
                uploadRemoteImageToBlossom(
                    imageUrl = url,
                    signer = signer,
                    maxBytes = MediaProcessor.AVATAR_MAX_BYTES,
                    alt = "Profile picture for ${profile.name}",
                    prefix = "fb-avatar",
                ).url
            }.getOrNull()
        } ?: bridge.nostrAvatarUrl

        val bannerUrl = profile.bannerUrl?.let { url ->
            runCatching {
                uploadRemoteImageToBlossom(
                    imageUrl = url,
                    signer = signer,
                    maxBytes = MediaProcessor.AVATAR_MAX_BYTES,
                    alt = "Profile banner for ${profile.name}",
                    prefix = "fb-banner",
                ).url
            }.getOrNull()
        } ?: bridge.nostrBannerUrl

        val report = publishProfileMetadata(
            signer = signer,
            name = profile.name,
            bio = profile.bio,
            pictureUrl = avatarUrl,
            bannerUrl = bannerUrl,
            website = profile.canonicalUrl,
            relays = relays,
        )

        accountRepository.updateAccount(bridge.nostrPubkey) { acc ->
            acc.copy(displayName = profile.name, pictureUrl = avatarUrl)
        }

        val updated = bridge.copy(
            fbPageId = profile.pageId ?: bridge.fbPageId,
            fbName = profile.name,
            fbBio = profile.bio,
            fbAvatarUrl = profile.avatarUrl ?: bridge.fbAvatarUrl,
            nostrAvatarUrl = avatarUrl,
            nostrBannerUrl = bannerUrl,
            lastStatus = if (report.succeeded) "profile refreshed" else "profile updated locally",
            lastError = if (report.succeeded) null else "No relay accepted profile update",
        )
        dao.update(updated)
        updated
    }

    /** Updates the sync interval and immediately re-schedules the wakeup alarm. */
    suspend fun updateSyncInterval(bridgeId: Long, intervalMinutes: Int) = withContext(Dispatchers.IO) {
        val bridge = dao.getById(bridgeId) ?: return@withContext
        val clamped = intervalMinutes.coerceAtLeast(FacebookBridgeAlarmScheduler.MIN_INTERVAL_MINUTES)
        val updated = bridge.copy(syncIntervalMinutes = clamped)
        val nextSyncAt = if (updated.enabled) alarmScheduler.schedule(updated) else null
        dao.update(updated.copy(nextSyncAt = nextSyncAt))
    }

    /** Enables or pauses automatic alarm wakeups for a bridge. */
    suspend fun setBridgeEnabled(bridgeId: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        val bridge = dao.getById(bridgeId) ?: return@withContext
        val nextSyncAt = if (enabled) {
            alarmScheduler.schedule(bridge.copy(enabled = true))
        } else {
            alarmScheduler.cancel(bridge.id)
            null
        }
        dao.update(
            bridge.copy(
                enabled = enabled,
                nextSyncAt = nextSyncAt,
                lastStatus = if (enabled) "auto-sync enabled" else "paused",
            ),
        )
    }

    /** Toggles whether bridged notes append the original Facebook link. */
    suspend fun setIncludeSourceLink(bridgeId: Long, include: Boolean) = withContext(Dispatchers.IO) {
        val bridge = dao.getById(bridgeId) ?: return@withContext
        dao.update(bridge.copy(includeSourceLink = include))
    }

    /**
     * Removes a bridge, cancels its alarm, and optionally deletes the generated
     * Nostr account from [AccountRepository].
     */
    suspend fun deleteBridge(bridgeId: Long, deleteNostrAccount: Boolean) = withContext(Dispatchers.IO) {
        val bridge = dao.getById(bridgeId) ?: return@withContext
        alarmScheduler.cancel(bridge.id)
        dao.deleteById(bridge.id)
        if (deleteNostrAccount) {
            runCatching { accountRepository.removeAccount(bridge.nostrPubkey) }
                .onFailure { Timber.w(it, "fb-bridge: failed removing bridge account %s", bridge.nostrPubkey) }
        }
        syncLocks.remove(bridgeId)
    }

    /** Re-schedules all enabled bridges (called on boot, update, permission change, cold start). */
    suspend fun rescheduleAllEnabledBridges() = withContext(Dispatchers.IO) {
        val bridges = dao.getAll()
        val scheduled = alarmScheduler.rescheduleAll(bridges)
        for (bridge in bridges) {
            val newNext = scheduled[bridge.id]
            if (newNext != null && newNext != bridge.nextSyncAt) {
                dao.update(bridge.copy(nextSyncAt = newNext))
            }
        }
    }

    /** Cancels all pending bridge alarms (called before duress data wipe). */
    suspend fun cancelAllAlarms() = withContext(Dispatchers.IO) {
        val bridges = runCatching { dao.getAll() }.getOrDefault(emptyList())
        alarmScheduler.cancelAll(bridges)
    }

    /** Syncs every currently enabled bridge sequentially. */
    suspend fun syncAllEnabledBridges(): List<BridgeSyncResult> = withContext(Dispatchers.IO) {
        dao.getAllEnabled().map { bridge -> syncBridge(bridge.id, rescheduleAfter = true) }
    }

    // ── Internals ────────────────────────────────────────────────────────────

    private suspend fun publishPostToNostr(
        bridge: FacebookBridgeEntity,
        post: FacebookPostData,
        signer: NostrSigner,
        relays: List<String>,
    ): Pair<String, Int> {
        val uploadedMedia = mutableListOf<UploadedBridgeMedia>()
        val compress = appSettings.blossomCompress.value

        for ((idx, imageUrl) in post.imageUrls.withIndex()) {
            try {
                val uploaded = uploadRemoteImageToBlossom(
                    imageUrl = imageUrl,
                    signer = signer,
                    maxBytes = null,
                    compress = compress,
                    alt = "Photo ${idx + 1} from ${bridge.fbName}",
                    prefix = "fb-post",
                )
                uploadedMedia += uploaded
            } catch (e: Exception) {
                Timber.w(e, "fb-bridge: failed Blossom upload for image %d of post %s", idx, post.fingerprint)
                // If this was a photo-only post and every image failed, abort so we retry later.
                if (post.text.isBlank() && post.sharedText.isNullOrBlank() && idx == post.imageUrls.lastIndex && uploadedMedia.isEmpty()) {
                    throw e
                }
            }
        }

        val unsigned = FacebookBridgeNoteBuilder.buildNote(
            pubkey = signer.pubkey,
            post = post,
            uploadedMedia = uploadedMedia,
            includeSourceLink = bridge.includeSourceLink,
        )
        if (unsigned.content.isBlank()) {
            error("Post had no publishable content after media upload")
        }

        val signed = signer.signEvent(unsigned).getOrThrow()
        val report = relayPublisher.publish(signed, relays)
        if (!report.succeeded) {
            error("No Nostr relay accepted the note (tried ${relays.size} relays)")
        }
        return signed.id to uploadedMedia.size
    }

    private suspend fun publishProfileMetadata(
        signer: NostrSigner,
        name: String,
        bio: String,
        pictureUrl: String?,
        bannerUrl: String?,
        website: String,
        relays: List<String>,
    ): BridgePublishReport {
        val profileContent = ProfileContent(
            name = name,
            displayName = name,
            about = bio.takeIf { it.isNotBlank() },
            picture = pictureUrl,
            banner = bannerUrl,
            website = website,
        )
        val json = NostrJson.encodeToString(ProfileContent.serializer(), profileContent)
        val unsigned = UnsignedEvent(
            pubkey = signer.pubkey,
            kind = EventKind.METADATA,
            content = json,
        )
        val signed = signer.signEvent(unsigned).getOrThrow()
        profileRepository.processEvent(signed)
        return relayPublisher.publish(signed, relays)
    }

    private suspend fun uploadRemoteImageToBlossom(
        imageUrl: String,
        signer: NostrSigner,
        maxBytes: Long?,
        compress: Boolean = true,
        alt: String,
        prefix: String,
    ): UploadedBridgeMedia {
        val stagingDir = File(context.cacheDir, "fb-bridge-staging")
        val downloaded = fetcher.downloadImageToFile(imageUrl, stagingDir, prefix)
        var preparedFile: File? = null
        try {
            val prepared = MediaProcessor.prepareImageMedia(
                context = context,
                uri = Uri.fromFile(downloaded),
                maxBytes = maxBytes,
                compress = compress,
            )
            val fileToUpload = prepared?.file?.also { preparedFile = it } ?: downloaded
            val mime = prepared?.mime ?: "image/jpeg"
            val ext = prepared?.extension ?: downloaded.extension.ifBlank { "jpg" }

            val dims = readImageDimensions(fileToUpload)
            val sha256 = BlossomClient.sha256Hex(fileToUpload)
            val sizeBytes = fileToUpload.length()

            val blossomUrl = blossomUploader.upload(
                file = fileToUpload,
                mime = mime,
                preferredServer = null,
                signer = signer,
                alt = alt,
                extension = ext,
            )

            // Record the uploaded media in T-Post's Blossom gallery index under the bridge account.
            val blob = BlossomBlobEntity(
                accountPubkey = signer.pubkey,
                url = blossomUrl,
                server = serverOf(blossomUrl),
                sha256 = sha256,
                name = "${prefix}-${System.currentTimeMillis()}.$ext",
                mime = mime,
                size = sizeBytes,
                extension = ext,
                createdAt = System.currentTimeMillis(),
            )
            runCatching { blossomBlobDao.insert(blob) }

            return UploadedBridgeMedia(
                url = blossomUrl,
                mime = mime,
                sha256 = sha256,
                sizeBytes = sizeBytes,
                width = dims?.first,
                height = dims?.second,
            )
        } finally {
            runCatching { downloaded.delete() }
            runCatching { preparedFile?.delete() }
        }
    }

    private suspend fun resolveRelaysForNewBridge(): List<String> {
        val activeRelays = accountRepository.activeAccount.first()
            ?.effectiveRelays()
            ?.filter { it.startsWith("wss://") }
            .orEmpty()
        return if (activeRelays.isNotEmpty()) activeRelays else Tunables.NEW_INSTALL_RELAYS
    }

    private fun readImageDimensions(file: File): Pair<Int, Int>? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }.getOrNull()

    private fun serverOf(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return ""
        val authority = url.substring(schemeEnd + 3).substringBefore('/')
        return BlossomServerUrl.normalize(authority) ?: "https://$authority"
    }

    private fun previewOf(post: FacebookPostData): String {
        val text = post.text.ifBlank { post.sharedText.orEmpty() }.ifBlank { post.linkTitle.orEmpty() }
        return if (text.isNotBlank()) {
            text.replace(Regex("""\s+"""), " ").trim().take(140)
        } else if (post.imageUrls.isNotEmpty()) {
            "[${post.imageUrls.size} photo${if (post.imageUrls.size == 1) "" else "s"}]"
        } else {
            "[post]"
        }
    }
}
