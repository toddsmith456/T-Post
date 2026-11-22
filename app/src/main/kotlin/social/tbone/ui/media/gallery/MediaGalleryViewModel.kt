package social.tbone.ui.media.gallery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import social.tbone.db.BlossomBlobEntity
import social.tbone.media.BlossomLibrary
import social.tbone.media.MediaLayout
import social.tbone.media.MediaSort
import social.tbone.media.MediaSorter
import social.tbone.media.UploadKind
import social.tbone.media.blossom.BlossomServerUrl
import social.tbone.settings.AppSettings
import javax.inject.Inject

/** What the MEDIA tab renders. */
data class MediaUiState(
    val files: List<BlossomBlobEntity> = emptyList(),
    val sort: MediaSort = MediaSort.DATE,
    val descending: Boolean = true,
    val layout: MediaLayout = MediaLayout.GRID,
    /** Enabled Blossom servers (the upload target list). */
    val servers: List<String> = emptyList(),
    /** Server chosen for the next upload; null = default, then random failover. */
    val selectedServer: String? = null,
    /** Non-null while an upload batch is running — the kind being uploaded. */
    val uploadingKind: UploadKind? = null,
    /** Files finished in the current batch, for "3 / 7" progress. */
    val uploadedInBatch: Int = 0,
    val batchSize: Int = 0,
    /** Row currently being deleted on its server. */
    val deletingId: Long? = null,
    /** True while probing & adding an external Blossom URL. */
    val addingLink: Boolean = false,
    /** Transient banner text (copy confirmations, upload results, errors). */
    val message: String? = null,
    val messageIsError: Boolean = false,
) {
    val totalBytes: Long get() = files.sumOf { it.size }
    val serverCount: Int get() = files.map { it.server }.distinct().size
    val isEmpty: Boolean get() = files.isEmpty()
}

/**
 * Owns the MEDIA tab: the gallery, its sort/layout state, uploads and
 * server-side deletes.
 *
 * Uploads are the only way content enters the app — there is no composer and no
 * note publishing anywhere in T-Post — so a finished upload copies the Blossom
 * link straight to the clipboard, which is the whole "share to any Nostr
 * client" workflow.
 */
@HiltViewModel
class MediaGalleryViewModel @Inject constructor(
    private val library: BlossomLibrary,
    private val appSettings: AppSettings,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MediaUiState())
    val uiState: StateFlow<MediaUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                library.uploads,
                appSettings.mediaSort,
                appSettings.mediaSortDescending,
                appSettings.mediaLayout,
            ) { files, sortId, descending, layoutId ->
                val sort = MediaSort.fromId(sortId)
                GalleryView(
                    files = MediaSorter.apply(files, sort, descending),
                    sort = sort,
                    descending = descending,
                    layout = MediaLayout.fromId(layoutId),
                )
            }.collect { view ->
                _uiState.update {
                    it.copy(
                        files = view.files,
                        sort = view.sort,
                        descending = view.descending,
                        layout = view.layout,
                    )
                }
            }
        }
        viewModelScope.launch {
            appSettings.blossomServers.collect { servers ->
                _uiState.update { state ->
                    val selected = state.selectedServer?.takeIf { it in servers }
                    state.copy(servers = servers.sorted(), selectedServer = selected)
                }
            }
        }
    }

    // ── View state ───────────────────────────────────────────────────────────

    /** Picking the key that is already active flips the direction. */
    fun setSort(sort: MediaSort) {
        val state = _uiState.value
        val descending = if (state.sort == sort) !state.descending else sort.defaultDescending
        persistSort(sort, descending)
    }

    fun toggleDirection() {
        val state = _uiState.value
        persistSort(state.sort, !state.descending)
    }

    fun setLayout(layout: MediaLayout) {
        _uiState.update { it.copy(layout = layout) }
        viewModelScope.launch { appSettings.setMediaLayout(layout.id) }
    }

    fun setLayoutFromToggle() {
        setLayout(if (_uiState.value.layout == MediaLayout.GRID) MediaLayout.LIST else MediaLayout.GRID)
    }

    fun selectServer(server: String?) {
        _uiState.update { it.copy(message = null, selectedServer = server) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null, messageIsError = false) }
    }

    // ── Uploads ──────────────────────────────────────────────────────────────

    /**
     * Uploads [uris] one at a time. Failures do not abort the batch: each file is
     * independent, and the summary says exactly how many made it where.
     */
    fun upload(uris: List<Uri>, kind: UploadKind) {
        if (uris.isEmpty()) return
        if (_uiState.value.uploadingKind != null) {
            _uiState.update { it.copy(message = "an upload is already running", messageIsError = true) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    uploadingKind = kind,
                    uploadedInBatch = 0,
                    batchSize = uris.size,
                    message = null,
                    messageIsError = false,
                )
            }
            val server = _uiState.value.selectedServer
            var done = 0
            val failures = mutableListOf<String>()
            var lastUrl: String? = null
            for (uri in uris) {
                try {
                    val blob = library.upload(uri, kind, server)
                    lastUrl = blob.url
                    done += 1
                    _uiState.update { it.copy(uploadedInBatch = done) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
                    failures += "$name: ${error.message ?: "upload failed"}"
                }
            }

            // The point of uploading is the link: hand it over immediately.
            if (lastUrl != null) copyToClipboard(lastUrl)

            val message = buildString {
                if (done > 0) {
                    append(
                        if (done == 1) "uploaded · link copied"
                        else "$done files uploaded · last link copied",
                    )
                }
                if (failures.isNotEmpty()) {
                    if (done > 0) append(" · ")
                    append(failures.joinToString(" | "))
                }
            }
            _uiState.update {
                it.copy(
                    uploadingKind = null,
                    uploadedInBatch = 0,
                    batchSize = 0,
                    message = message.ifBlank { null },
                    messageIsError = failures.isNotEmpty(),
                )
            }
        }
    }

    /** Adds an existing Blossom URL directly to the user's MEDIA gallery. */
    fun addBlossomLink(rawUrl: String, customName: String?, onAdded: () -> Unit) {
        if (_uiState.value.addingLink) return
        viewModelScope.launch {
            _uiState.update { it.copy(addingLink = true, message = null, messageIsError = false) }
            runCatching {
                library.addExternalLink(rawUrl, customName)
            }.onSuccess { blob ->
                _uiState.update {
                    it.copy(
                        addingLink = false,
                        message = "added ${blob.name} · ${hostOf(blob)}",
                        messageIsError = false,
                    )
                }
                onAdded()
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        addingLink = false,
                        message = error.message ?: "could not add Blossom link",
                        messageIsError = true,
                    )
                }
            }
        }
    }

    // ── Files ────────────────────────────────────────────────────────────────

    fun copyLink(blob: BlossomBlobEntity) {
        copyToClipboard(blob.url)
        _uiState.update { it.copy(message = "link copied · ${hostOf(blob)}", messageIsError = false) }
    }

    fun copyHash(blob: BlossomBlobEntity) {
        copyToClipboard(blob.sha256)
        _uiState.update { it.copy(message = "sha256 copied", messageIsError = false) }
    }

    /**
     * Asks the server to delete the blob (BUD-02). The row only disappears when
     * the server confirms, so the gallery never lies about what is still there.
     */
    fun requestDelete(blob: BlossomBlobEntity) {
        if (_uiState.value.deletingId != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(deletingId = blob.id, message = null, messageIsError = false) }
            var message = ""
            var isError = false
            try {
                library.requestDelete(blob)
                message = "deleted from ${hostOf(blob)}"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "delete failed"
                isError = true
            }
            _uiState.update {
                it.copy(deletingId = null, message = message, messageIsError = isError)
            }
        }
    }

    /** Drops the row without touching the server — for blobs that are gone. */
    fun forget(blob: BlossomBlobEntity) {
        viewModelScope.launch {
            library.forget(blob)
            _uiState.update {
                it.copy(message = "removed from this list", messageIsError = false)
            }
        }
    }

    // ── internals ────────────────────────────────────────────────────────────

    private fun persistSort(sort: MediaSort, descending: Boolean) {
        _uiState.update { it.copy(sort = sort, descending = descending) }
        viewModelScope.launch { appSettings.setMediaSort(sort.id, descending) }
    }

    private fun hostOf(blob: BlossomBlobEntity): String =
        BlossomServerUrl.domain(blob.server).ifEmpty { blob.server }

    private fun copyToClipboard(text: String) {
        runCatching {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
            clipboard.setPrimaryClip(ClipData.newPlainText("Blossom link", text))
        }
    }
}

/** One emission of the gallery's (files + view state) combination. */
private data class GalleryView(
    val files: List<BlossomBlobEntity>,
    val sort: MediaSort,
    val descending: Boolean,
    val layout: MediaLayout,
)
