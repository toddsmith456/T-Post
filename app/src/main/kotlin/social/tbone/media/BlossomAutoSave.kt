package social.tbone.media

import kotlinx.coroutines.flow.first
import social.tbone.account.AccountRepository
import social.tbone.db.BlossomBlobDao
import social.tbone.db.BlossomBlobEntity
import social.tbone.db.MediaFolderDao
import social.tbone.db.MediaFolderEntity
import social.tbone.media.blossom.BlossomServerUrl
import social.tbone.settings.AppSettings
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Per-tool "save every Blossom link the tool creates into the MEDIA app"
 * toggles.
 *
 * Every tool that uploads media to Blossom creates a public link — a picture
 * post, a scheduled note, a bridged video, a queued outbox attachment, an
 * avatar. Flipping a tool's toggle on records that link in a dedicated folder
 * in the MEDIA gallery (e.g. Outbox → the "Outbox" folder), so nothing the
 * tool makes is lost and every tool's uploads can be found in one place.
 *
 * The feature never breaks the caller: any failure (no active account, no
 * network, folder creation error) is logged and swallowed. The caller is the
 * normal upload path — a media link that could not be saved is still
 * successfully uploaded.
 */
@Singleton
class BlossomAutoSave @Inject constructor(
    private val appSettings: AppSettings,
    private val accountRepository: AccountRepository,
    private val dao: BlossomBlobDao,
    private val folderDao: MediaFolderDao,
) {

    /** Blossom-uploading tools that can auto-save their links into MEDIA. */
    enum class Tool(val id: String, val folderName: String) {
        OUTBOX("outbox", "Outbox"),
        MEME_MACHINE("meme_machine", "Meme Machine"),
        SCHEDULED_NOTES("scheduled_notes", "Scheduled Notes"),
        BRIDGE("bridge", "Facebook Bridge"),
        PROFILE("profile", "Profile"),
    }

    companion object {
        private const val MAX_FOLDER_NAME_LEN = 64
    }

    /**
     * Records [url] in [tool]'s MEDIA folder when that tool's toggle is on.
     *
     * If the URL already has a row in the target folder, nothing happens. If
     * the URL already has a row elsewhere in the gallery (scheduled notes and
     * the bridge both record at the root), that row is moved into the folder
     * instead of being duplicated — the file still shows up under all files.
     *
     * @param mime MIME type of the bytes as uploaded.
     * @param extension bare extension used in the blob URL, or "".
     * @param sizeBytes byte length of the uploaded bytes.
     * @param name display name to show in the gallery.
     * @param sha256 lower-case hex SHA-256 of the uploaded bytes (BUD-01 `x`), or null when unknown.
     */
    suspend fun saveIfEnabled(
        tool: Tool,
        url: String,
        mime: String,
        extension: String,
        sizeBytes: Long,
        name: String,
        sha256: String? = null,
    ) {
        if (url.isBlank()) return
        if (!appSettings.blossomAutoSaveEnabled(tool.id)) return
        runCatching {
            val account = accountRepository.activeAccount.first() ?: return
            val folder = folderFor(account.pubkey, tool.folderName) ?: return
            if (dao.countUrlInFolder(account.pubkey, url, folder.id) > 0) return
            val existing = dao.findByUrl(account.pubkey, url)
            if (existing != null) {
                if (existing.folderId == folder.id) return
                dao.setFolder(listOf(existing.id), folder.id)
                Timber.i("auto-save: moved %s into %s", url.take(100), tool.folderName)
            } else {
                dao.insert(
                    BlossomBlobEntity(
                        accountPubkey = account.pubkey,
                        url = url,
                        server = serverOf(url),
                        sha256 = sha256.orEmpty(),
                        name = name.ifBlank { "auto-saved-${System.currentTimeMillis()}.${extension.ifBlank { "bin" }}" },
                        mime = mime.ifBlank { "application/octet-stream" },
                        size = sizeBytes,
                        extension = extension,
                        createdAt = System.currentTimeMillis(),
                        folderId = folder.id,
                    ),
                )
                Timber.i("auto-save: recorded %s into %s", url.take(100), tool.folderName)
            }
        }.onFailure { e ->
            Timber.w(e, "auto-save: failed for tool=%s url=%s", tool.id, url.take(100))
        }
    }

    /** Returns the folder for [name], creating it when missing. Null on failure. */
    private suspend fun folderFor(pubkey: String, name: String): MediaFolderEntity? {
        val existing = folderDao.getAllForAccount(pubkey)
            .firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (existing != null) return existing
        val id = folderDao.insert(
            MediaFolderEntity(
                accountPubkey = pubkey,
                name = sanitizeFolderName(name),
                createdAt = System.currentTimeMillis(),
            ),
        )
        return folderDao.getById(id)
    }

    private fun sanitizeFolderName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\u0000-\\u001F"), "")
            .replace(Regex("\\s+"), " ").trim()
        return cleaned.take(MAX_FOLDER_NAME_LEN).ifBlank { "Media" }
    }

    private fun serverOf(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return ""
        val authority = url.substring(schemeEnd + 3).substringBefore('/')
        return BlossomServerUrl.normalize(authority) ?: "https://$authority"
    }
}
