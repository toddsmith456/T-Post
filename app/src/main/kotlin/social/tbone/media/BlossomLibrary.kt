package social.tbone.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.Request
import social.tbone.account.AccountRepository
import social.tbone.account.signer.NostrSignerFactory
import social.tbone.db.BlossomBlobDao
import social.tbone.db.BlossomBlobEntity
import social.tbone.di.ImageClientProvider
import social.tbone.media.blossom.BlossomAuth
import social.tbone.media.blossom.BlossomClient
import social.tbone.media.blossom.BlossomServerUrl
import social.tbone.media.blossom.BlossomUploader
import social.tbone.settings.AppSettings
import timber.log.Timber
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The MEDIA tab's storage layer: uploads files to Blossom and remembers what
 * went where.
 *
 * There is no note, no relay and no event anywhere in this path — the Blossom
 * upload *is* the output. Every successful upload is recorded in
 * `blossom_blobs` so the gallery can list it, sort it, and hand the user a
 * copyable link.
 */
@Singleton
class BlossomLibrary @Inject constructor(
    private val dao: BlossomBlobDao,
    private val accountRepository: AccountRepository,
    private val signerFactory: NostrSignerFactory,
    private val uploader: BlossomUploader,
    private val appSettings: AppSettings,
    @ApplicationContext private val context: Context,
) {

    /** The active account's uploaded files, newest first. */
    val uploads: Flow<List<BlossomBlobEntity>> = accountRepository.activeAccount
        .map { it?.pubkey }
        .distinctUntilChanged()
        .flatMapLatest { pubkey ->
            if (pubkey.isNullOrEmpty()) flowOf(emptyList()) else dao.observeForAccount(pubkey)
        }

    /**
     * Prepares [uri], uploads it to Blossom and records the result.
     *
     * @param server a specific server from the pool, or null for
     *   default-then-random failover (see [BlossomUploader]).
     * @throws IllegalStateException when there is no active account.
     */
    suspend fun upload(
        uri: Uri,
        kind: UploadKind,
        server: String?,
    ): BlossomBlobEntity = withContext(Dispatchers.IO) {
        val signer = signerFactory.forActiveAccount()
            ?: error("no active account — add one first")

        val displayName = displayNameOf(uri)
        var staged: File? = null
        var ownedStage = false
        try {
            val prepared = when (kind) {
                UploadKind.IMAGE -> MediaProcessor.prepareImageMedia(
                    context,
                    uri,
                    compress = appSettings.blossomCompress.value,
                )?.also { staged = it.file; ownedStage = true }

                UploadKind.VIDEO -> MediaProcessor.prepareVideoMedia(
                    context,
                    uri,
                    compress = appSettings.blossomCompress.value,
                )?.also { staged = it.file; ownedStage = true }

                UploadKind.AUDIO -> MediaProcessor.prepareAudioMedia(
                    context,
                    uri,
                    compress = appSettings.blossomAudioCompress.value,
                )?.also { staged = it.file; ownedStage = true }

                UploadKind.FILE -> stageArbitraryFile(uri, displayName)?.also {
                    staged = it.file
                    ownedStage = true
                }
            } ?: error("could not read this file")

            val mime = FileKinds.mimeFor(prepared.mime, displayName)
            val extension = prepared.extension.ifBlank { FileKinds.extensionOf(displayName) }

            val url = uploader.upload(
                file = prepared.file,
                mime = mime,
                preferredServer = server,
                signer = signer,
                alt = "Uploading ${displayName.ifBlank { kind.id }}",
                extension = extension,
            )

            val sha256 = sha256FromUrl(url) ?: BlossomClient.sha256Hex(prepared.file)
            val blob = BlossomBlobEntity(
                accountPubkey = signer.pubkey,
                url = url,
                server = serverOf(url),
                sha256 = sha256,
                name = nameFor(displayName, kind, extension),
                mime = mime,
                size = prepared.file.length(),
                extension = extension,
                createdAt = System.currentTimeMillis(),
            )
            val id = dao.insert(blob)
            Timber.i("blossom library: recorded %s (%d bytes) -> %s", blob.name, blob.size, blob.server)
            blob.copy(id = id)
        } finally {
            // Staging files live in cacheDir; the gallery keeps metadata only.
            if (ownedStage) runCatching { staged?.delete() }
        }
    }

    /**
     * Uploads an already-downloaded local [file] directly to Blossom (without
     * re-transcoding) and records the resulting blob in the MEDIA gallery.
     * Used immediately after [LinkedMediaDownloader] finishes downloading video
     * or audio from an external link.
     */
    suspend fun uploadLocalFile(
        file: File,
        displayName: String,
        mime: String,
        extension: String,
        preferredServer: String?,
    ): BlossomBlobEntity = withContext(Dispatchers.IO) {
        val signer = signerFactory.forActiveAccount()
            ?: error("no active account — add one first")
        require(file.exists() && file.length() > 0L) { "downloaded file is empty or missing" }

        val resolvedExt = extension.ifBlank { FileKinds.extensionOf(displayName) }
        val resolvedMime = FileKinds.mimeFor(mime, displayName)
        val url = uploader.upload(
            file = file,
            mime = resolvedMime,
            preferredServer = preferredServer,
            signer = signer,
            alt = "Uploading $displayName",
            extension = resolvedExt,
        )
        val sha256 = sha256FromUrl(url) ?: BlossomClient.sha256Hex(file)
        val blob = BlossomBlobEntity(
            accountPubkey = signer.pubkey,
            url = url,
            server = serverOf(url),
            sha256 = sha256,
            name = displayName.ifBlank { "tpost-media.$resolvedExt".trimEnd('.') },
            mime = resolvedMime,
            size = file.length(),
            extension = resolvedExt,
            createdAt = System.currentTimeMillis(),
        )
        val id = dao.insert(blob)
        Timber.i("blossom library: recorded downloaded media %s (%d bytes) -> %s", blob.name, blob.size, blob.server)
        blob.copy(id = id)
    }

    /**
     * Asks the server that holds [blob] to delete it (BUD-02 `DELETE /<sha256>`
     * with a kind 24242 `t=delete` token) and drops the row when the server
     * confirms.
     *
     * A server is free to refuse (paywall, read-only, already gone) — the
     * exception message carries its reason so the UI can show it verbatim.
     */
    suspend fun requestDelete(blob: BlossomBlobEntity) = withContext(Dispatchers.IO) {
        val signer = signerFactory.forActiveAccount()
            ?: error("no active account — add one first")

        val token = BlossomAuth.header(
            signer = signer,
            type = BlossomAuth.TYPE_DELETE,
            alt = "Deleting ${blob.name}",
            hash = blob.sha256,
            size = blob.size,
            servers = listOf(blob.server),
        )

        val request = Request.Builder()
            .url(blob.url)
            .header("Authorization", token)
            .delete()
            .build()

        ImageClientProvider.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val reason = response.header(BlossomServerUrl.REASON_HEADER)
                    ?: response.message.ifBlank { "HTTP ${response.code}" }
                throw IOException("${BlossomServerUrl.domain(blob.server)}: $reason")
            }
        }
        dao.deleteById(blob.id)
        Timber.i("blossom library: deleted %s from %s", blob.sha256, blob.server)
    }

    /**
     * Registers an existing Blossom (or direct media) URL as a tracked file in
     * the active account's MEDIA gallery without re-uploading bytes.
     *
     * Performs a lightweight Tor-aware HTTP HEAD request to fill in MIME type
     * and file size when reachable, falling back gracefully to URL metadata if
     * the server refuses HEAD or the device is offline.
     */
    suspend fun addExternalLink(
        rawUrl: String,
        customName: String? = null,
    ): BlossomBlobEntity = withContext(Dispatchers.IO) {
        val account = accountRepository.activeAccount.first()
            ?: error("no active account — add one first")

        val parsed = BlossomLinkParser.parse(rawUrl, customName)
            ?: throw IllegalArgumentException("enter a valid Blossom URL (e.g. https://blossom.primal.net/<sha256>.jpg)")

        val existing = dao.findByUrl(account.pubkey, parsed.url)
        if (existing != null) {
            throw IllegalStateException("this Blossom link is already in your media library")
        }

        var mime = parsed.guessedMime
        var extension = parsed.extension
        var sizeBytes = 0L

        // Best-effort HEAD probe for Content-Type and Content-Length.
        runCatching {
            val req = Request.Builder()
                .url(parsed.url)
                .head()
                .build()
            ImageClientProvider.client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val headerMime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                    if (!headerMime.isNullOrBlank() && headerMime != "application/octet-stream") {
                        mime = headerMime
                        if (extension.isBlank()) {
                            extension = BlossomLinkParser.extensionFromMime(headerMime)
                        }
                    }
                    val contentLength = resp.header("Content-Length")?.toLongOrNull()
                    if (contentLength != null && contentLength > 0L) {
                        sizeBytes = contentLength
                    }
                }
            }
        }

        val finalName = if (extension.isNotBlank() && !parsed.suggestedName.contains('.')) {
            "${parsed.suggestedName}.$extension"
        } else {
            parsed.suggestedName
        }

        val blob = BlossomBlobEntity(
            accountPubkey = account.pubkey,
            url = parsed.url,
            server = parsed.server,
            sha256 = parsed.sha256,
            name = finalName,
            mime = FileKinds.mimeFor(mime, finalName),
            size = sizeBytes,
            extension = extension,
            createdAt = System.currentTimeMillis(),
        )
        val id = dao.insert(blob)
        Timber.i("blossom library: added external link %s (%s, %d bytes)", blob.name, blob.mime, blob.size)
        blob.copy(id = id)
    }

    /** Forgets a row locally without contacting the server (the bytes stay). */
    suspend fun forget(blob: BlossomBlobEntity) {
        dao.deleteById(blob.id)
    }

    // ── internals ────────────────────────────────────────────────────────────

    private fun stageArbitraryFile(uri: Uri, displayName: String): PreparedMedia? = runCatching {
        val safeName = sanitizeFileName(displayName).ifBlank { "upload-${System.currentTimeMillis()}" }
        val dir = File(context.cacheDir, "blossom-staging").apply { mkdirs() }
        val target = File(dir, safeName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output, DEFAULT_BUFFER_SIZE) }
        } ?: return@runCatching null
        val mime = FileKinds.mimeFor(
            context.contentResolver.getType(uri),
            safeName,
        )
        PreparedMedia(
            file = target,
            mime = mime,
            extension = FileKinds.extensionOf(safeName),
        )
    }.getOrNull()

    /** Original file name from the picker, or "" when the provider hides it. */
    private fun displayNameOf(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull().orEmpty()

    private fun nameFor(displayName: String, kind: UploadKind, extension: String): String {
        val cleaned = sanitizeFileName(displayName)
        if (cleaned.isNotBlank()) return cleaned
        val suffix = extension.ifBlank { kind.id }
        return "${kind.id}-${System.currentTimeMillis()}.$suffix"
    }

    private fun sanitizeFileName(name: String): String = name
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replace(Regex("[\\u0000-\\u001F]"), "")
        .trim()

    /** `<server>/<sha256>.ext` → the hash. Null when the URL is not a blob URL. */
    private fun sha256FromUrl(url: String): String? {
        val segment = url.substringAfterLast('/').substringBefore('?').substringBefore('.')
        return segment.takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }
    }

    /** The server that actually accepted the upload (failover may differ). */
    private fun serverOf(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return ""
        val authority = url.substring(schemeEnd + 3).substringBefore('/')
        return BlossomServerUrl.normalize(authority) ?: "https://$authority"
    }
}
