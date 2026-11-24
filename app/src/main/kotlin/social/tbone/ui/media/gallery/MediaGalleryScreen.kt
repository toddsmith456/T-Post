package social.tbone.ui.media.gallery

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import social.tbone.db.BlossomBlobEntity
import social.tbone.media.FileKinds
import social.tbone.media.MediaFormat
import social.tbone.media.MediaLayout
import social.tbone.media.MediaSort
import social.tbone.media.UploadKind
import social.tbone.ui.theme.BonyColors
import social.tbone.ui.theme.BonyType
import social.tbone.media.FileCategory
import social.tbone.ui.media.LocalVideoQuality
import social.tbone.ui.media.ImageViewer
import social.tbone.ui.media.VideoViewerDialog
import social.tbone.ui.theme.appBorder
import social.tbone.ui.theme.appCornerShape

/**
 * The MEDIA tab — T-Post's whole point.
 *
 * A file manager for the Blossom servers you upload to: grid or list, sorted by
 * date / name / size / type / server, with a per-file menu that copies the blob
 * link (the thing you paste into any Nostr client) or asks the server to delete
 * it. The "+" button is the old compose screen, reduced to what T-Post actually
 * does: push bytes to Blossom, no event, no note.
 */
@Composable
fun MediaGalleryScreen(
    onOpenBlossomSettings: () -> Unit,
    viewModel: MediaGalleryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val pendingSharedUrl by viewModel.pendingSharedUrl.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showUploadPanel by remember { mutableStateOf(false) }
    var showAddLinkDialog by remember { mutableStateOf(false) }
    var showDownloadLinkedSheet by remember { mutableStateOf(false) }
    var pendingKind by remember { mutableStateOf<UploadKind?>(null) }
    var deleteTarget by remember { mutableStateOf<BlossomBlobEntity?>(null) }
    var imagePreview by remember { mutableStateOf<String?>(null) }
    var videoPreview by remember { mutableStateOf<String?>(null) }
    val videoQuality = LocalVideoQuality.current

    // Sharing a link to T-Post automatically opens this tab and launches
    // "Download linked media" with the shared URL pre-filled and probed.
    LaunchedEffect(pendingSharedUrl) {
        val url = viewModel.consumePendingSharedUrl()
        if (url != null) {
            showUploadPanel = false
            showAddLinkDialog = false
            showDownloadLinkedSheet = true
            viewModel.setDownloadUrl(url)
            viewModel.probeLinkedMedia(url)
        }
    }

    // Tapping a file previews it if it is media, and copies the link otherwise —
    // the same "open" gesture a file manager has, tuned for a link-first app.
    val onOpenBlob: (BlossomBlobEntity) -> Unit = { blob ->
        when (FileKinds.categoryOf(blob.mime, blob.name)) {
            FileCategory.IMAGE -> imagePreview = blob.url
            FileCategory.VIDEO -> videoPreview = blob.url
            else -> viewModel.copyLink(blob)
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val kind = pendingKind
        pendingKind = null
        showUploadPanel = false
        if (!uris.isNullOrEmpty() && kind != null) viewModel.upload(uris, kind)
    }

    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(4_500)
            viewModel.clearMessage()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BonyColors.Bg),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            MediaTopBar(
                state = state,
                onToggleDirection = viewModel::toggleDirection,
                onPickSort = viewModel::setSort,
                onToggleLayout = viewModel::setLayoutFromToggle,
            )
            LibrarySummary(state = state)

            Box(modifier = Modifier.weight(1f)) {
                when {
                    state.isEmpty -> EmptyLibrary(
                        onUpload = { showUploadPanel = true },
                    )

                    state.layout == MediaLayout.GRID -> MediaGrid(
                        files = state.files,
                        onOpenBlob = onOpenBlob,
                        onCopyLink = viewModel::copyLink,
                        onCopyHash = viewModel::copyHash,
                        onOpen = { url -> openUrl(context, url) },
                        onShare = { url -> shareUrl(context, url) },
                        onDelete = { blob -> deleteTarget = blob },
                        onForget = viewModel::forget,
                    )

                    else -> MediaList(
                        files = state.files,
                        onOpenBlob = onOpenBlob,
                        onCopyLink = viewModel::copyLink,
                        onCopyHash = viewModel::copyHash,
                        onOpen = { url -> openUrl(context, url) },
                        onShare = { url -> shareUrl(context, url) },
                        onDelete = { blob -> deleteTarget = blob },
                        onForget = viewModel::forget,
                    )
                }

                state.message?.let { message ->
                    MessageBanner(
                        message = message,
                        isError = state.messageIsError,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 12.dp, vertical = 84.dp),
                    )
                }

                state.uploadingKind?.let { kind ->
                    UploadProgressPill(
                        kind = kind,
                        done = state.uploadedInBatch,
                        total = state.batchSize,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 84.dp),
                    )
                }

                UploadFab(
                    enabled = state.uploadingKind == null,
                    onClick = { showUploadPanel = true },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 18.dp, bottom = 18.dp),
                )
            }
        }
    }

    if (showUploadPanel) {
        MediaUploadPanel(
            servers = state.servers,
            selectedServer = state.selectedServer,
            uploading = state.uploadingKind != null || downloadState.stage.isBusy,
            onSelectServer = viewModel::selectServer,
            onPickKind = { kind ->
                pendingKind = kind
                picker.launch(kind.pickerMimes)
            },
            onDownloadLinkedMedia = {
                showUploadPanel = false
                showDownloadLinkedSheet = true
            },
            onAddBlossomLink = {
                showUploadPanel = false
                showAddLinkDialog = true
            },
            onManageServers = {
                showUploadPanel = false
                onOpenBlossomSettings()
            },
            onDismiss = { showUploadPanel = false },
        )
    }

    if (showDownloadLinkedSheet) {
        LinkedMediaDownloaderSheet(
            downloadState = downloadState,
            servers = state.servers,
            selectedServer = state.selectedServer,
            onUrlChange = viewModel::setDownloadUrl,
            onProbe = viewModel::probeLinkedMedia,
            onSelectMediaType = viewModel::setDownloadMediaType,
            onSelectVideoFormat = viewModel::setDownloadVideoFormat,
            onSelectAudioFormat = viewModel::setDownloadAudioFormat,
            onSelectVideoQuality = viewModel::setDownloadVideoQuality,
            onSelectAudioQuality = viewModel::setDownloadAudioQuality,
            onSelectSpecificFormat = viewModel::selectSpecificFormat,
            onSelectServer = viewModel::selectServer,
            onStartDownload = {
                viewModel.startDownloadAndUpload {
                    showDownloadLinkedSheet = false
                    viewModel.resetDownloadSheet()
                }
            },
            onCancelDownload = viewModel::cancelLinkedDownload,
            onUpdateEngine = viewModel::updateYtDlpEngine,
            onDismiss = {
                showDownloadLinkedSheet = false
                viewModel.resetDownloadSheet()
            },
        )
    }

    if (showAddLinkDialog) {
        AddBlossomLinkDialog(
            adding = state.addingLink,
            onDismiss = { if (!state.addingLink) showAddLinkDialog = false },
            onAdd = { url, name ->
                viewModel.addBlossomLink(url, name) {
                    showAddLinkDialog = false
                }
            },
        )
    }

    imagePreview?.let { url ->
        ImageViewer(url = url, onClose = { imagePreview = null })
    }
    videoPreview?.let { url ->
        VideoViewerDialog(
            url = url,
            quality = videoQuality,
            onClose = { videoPreview = null },
        )
    }

    deleteTarget?.let { blob ->
        DeleteRequestDialog(
            blob = blob,
            onConfirm = {
                viewModel.requestDelete(blob)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }
}

// ── Top bar + summary ────────────────────────────────────────────────────────

@Composable
private fun MediaTopBar(
    state: MediaUiState,
    onToggleDirection: () -> Unit,
    onPickSort: (MediaSort) -> Unit,
    onToggleLayout: () -> Unit,
) {
    var sortMenu by remember { mutableStateOf(false) }

    Column(modifier = Modifier.statusBarsPadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "media",
                style = BonyType.title.copy(color = BonyColors.Text),
            )
            Spacer(Modifier.weight(1f))

            // Sort key + direction, as one control (like a file manager column header).
            Box {
                Row(
                    modifier = Modifier
                        .appBorder(1.dp, BonyColors.Rule)
                        .clickable { sortMenu = true }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${state.sort.label} ${if (state.descending) "↓" else "↑"}",
                        style = BonyType.tag.copy(color = BonyColors.TextDim),
                    )
                    Icon(
                        imageVector = Icons.Outlined.ArrowDropDown,
                        contentDescription = "sort order",
                        tint = BonyColors.TextMute,
                        modifier = Modifier.size(16.dp),
                    )
                }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    MediaSort.entries.forEach { sort ->
                        val active = sort == state.sort
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (active) {
                                        "${sort.label} ${if (state.descending) "↓" else "↑"}"
                                    } else {
                                        sort.label
                                    },
                                    style = BonyType.meta.copy(
                                        color = if (active) BonyColors.Accent else BonyColors.Text,
                                    ),
                                )
                            },
                            onClick = {
                                sortMenu = false
                                if (active) onToggleDirection() else onPickSort(sort)
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .appBorder(1.dp, BonyColors.Rule)
                    .clickable { onToggleLayout() }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
            ) {
                Icon(
                    imageVector = if (state.layout == MediaLayout.GRID) {
                        Icons.Outlined.GridView
                    } else {
                        Icons.Outlined.ViewList
                    },
                    contentDescription = "switch layout",
                    tint = BonyColors.TextDim,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(BonyColors.Rule))
}

@Composable
private fun LibrarySummary(state: MediaUiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val files = state.files.size
        val summary = if (files == 0) {
            "no files"
        } else {
            buildString {
                append(if (files == 1) "1 file" else "$files files")
                append(" · ")
                append(MediaFormat.bytes(state.totalBytes))
                if (state.serverCount > 1) {
                    append(" · ")
                    append("${state.serverCount} servers")
                }
            }
        }
        Text(
            text = summary,
            style = BonyType.metaDim.copy(color = BonyColors.TextMute),
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = state.servers.size.let { if (it == 1) "1 server pool" else "$it server pool" },
            style = BonyType.metaDim.copy(color = BonyColors.TextMute),
        )
    }
}

// ── Content: grid ────────────────────────────────────────────────────────────

@Composable
private fun MediaGrid(
    files: List<BlossomBlobEntity>,
    onOpenBlob: (BlossomBlobEntity) -> Unit,
    onCopyLink: (BlossomBlobEntity) -> Unit,
    onCopyHash: (BlossomBlobEntity) -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onDelete: (BlossomBlobEntity) -> Unit,
    onForget: (BlossomBlobEntity) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 118.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(files, key = { it.id }) { blob ->
            GridTile(
                blob = blob,
                onPreview = { onOpenBlob(blob) },
                onCopyLink = { onCopyLink(blob) },
                onCopyHash = { onCopyHash(blob) },
                onOpen = { onOpen(blob.url) },
                onShare = { onShare(blob.url) },
                onDelete = { onDelete(blob) },
                onForget = { onForget(blob) },
            )
        }
    }
}

@Composable
private fun GridTile(
    blob: BlossomBlobEntity,
    onPreview: () -> Unit,
    onCopyLink: () -> Unit,
    onCopyHash: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onForget: () -> Unit,
) {
    val category = FileKinds.categoryOf(blob.mime, blob.name)
    val shape = appCornerShape(MaterialTheme.shapes.small)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .appBorder(1.dp, BonyColors.Rule)
            .background(BonyColors.Surface)
            .clickable { onPreview() },
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
            if (FileKinds.isThumbnailable(blob.mime, blob.name)) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(blob.url)
                        .crossfade(true)
                        .build(),
                    contentDescription = blob.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    FileGlyph(mime = blob.mime, name = blob.name, size = 56.dp)
                }
            }

            // Type badge, like a file-manager extension column.
            Text(
                text = category.label,
                style = BonyType.caption.copy(color = BonyColors.TextDim),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .background(BonyColors.Bg.copy(alpha = 0.78f), shape)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )

            MediaOverflowMenu(
                blob = blob,
                onCopyLink = onCopyLink,
                onCopyHash = onCopyHash,
                onOpen = onOpen,
                onShare = onShare,
                onDelete = onDelete,
                onForget = onForget,
                modifier = Modifier.align(Alignment.TopEnd),
                onScrim = true,
            )
        }
        Column(modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)) {
            Text(
                text = blob.name,
                style = BonyType.meta.copy(color = BonyColors.Text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${MediaFormat.bytes(blob.size)} · ${MediaFormat.age(blob.createdAt)}",
                style = BonyType.metaDim.copy(color = BonyColors.TextMute),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ── Content: list ────────────────────────────────────────────────────────────

@Composable
private fun MediaList(
    files: List<BlossomBlobEntity>,
    onOpenBlob: (BlossomBlobEntity) -> Unit,
    onCopyLink: (BlossomBlobEntity) -> Unit,
    onCopyHash: (BlossomBlobEntity) -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onDelete: (BlossomBlobEntity) -> Unit,
    onForget: (BlossomBlobEntity) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(files, key = { it.id }) { blob ->
            ListRow(
                blob = blob,
                onPreview = { onOpenBlob(blob) },
                onCopyLink = { onCopyLink(blob) },
                onCopyHash = { onCopyHash(blob) },
                onOpen = { onOpen(blob.url) },
                onShare = { onShare(blob.url) },
                onDelete = { onDelete(blob) },
                onForget = { onForget(blob) },
            )
        }
    }
}

@Composable
private fun ListRow(
    blob: BlossomBlobEntity,
    onPreview: () -> Unit,
    onCopyLink: () -> Unit,
    onCopyHash: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onForget: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .appBorder(1.dp, BonyColors.Rule)
            .background(BonyColors.Surface)
            .clickable { onPreview() }
            .padding(start = 8.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (FileKinds.isThumbnailable(blob.mime, blob.name)) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(blob.url)
                        .crossfade(false)
                        .build(),
                    contentDescription = blob.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(appCornerShape(MaterialTheme.shapes.small)),
                )
            } else {
                FileGlyph(mime = blob.mime, name = blob.name, size = 42.dp)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = blob.name,
                style = BonyType.meta.copy(color = BonyColors.Text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(MediaFormat.bytes(blob.size))
                    append(" · ")
                    append(FileKinds.categoryOf(blob.mime, blob.name).label.lowercase())
                    append(" · ")
                    append(MediaFormat.age(blob.createdAt))
                    append(" · ")
                    append(MediaFormat.host(blob.server))
                },
                style = BonyType.metaDim.copy(color = BonyColors.TextMute),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MediaOverflowMenu(
            blob = blob,
            onCopyLink = onCopyLink,
            onCopyHash = onCopyHash,
            onOpen = onOpen,
            onShare = onShare,
            onDelete = onDelete,
            onForget = onForget,
        )
    }
}

// ── Per-file menu ────────────────────────────────────────────────────────────

@Composable
private fun MediaOverflowMenu(
    blob: BlossomBlobEntity,
    onCopyLink: () -> Unit,
    onCopyHash: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
    onScrim: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .then(
                    if (onScrim) {
                        Modifier
                            .padding(6.dp)
                            .background(BonyColors.Bg.copy(alpha = 0.72f), CircleShape)
                    } else {
                        Modifier
                    },
                )
                .clickable { expanded = true }
                .padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = "file actions",
                tint = BonyColors.TextDim,
                modifier = Modifier.size(16.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            FileMenuItem("copy link") { expanded = false; onCopyLink() }
            FileMenuItem("copy sha256") { expanded = false; onCopyHash() }
            FileMenuItem("share link…") { expanded = false; onShare() }
            FileMenuItem("open in browser") { expanded = false; onOpen() }
            FileMenuItem("request blossom delete", danger = true) { expanded = false; onDelete() }
            FileMenuItem("remove from this list") { expanded = false; onForget() }
        }
    }
}

@Composable
private fun FileMenuItem(
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                style = BonyType.meta.copy(
                    color = if (danger) BonyColors.Danger else BonyColors.Text,
                ),
            )
        },
        onClick = onClick,
    )
}

// ── Empty state, FAB, banners, dialogs ───────────────────────────────────────

@Composable
private fun EmptyLibrary(onUpload: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyGalleryArt()
        Spacer(Modifier.height(16.dp))
        Text(
            text = "nothing on your servers yet",
            style = BonyType.body.copy(color = BonyColors.Text),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Files you upload land here with a link you can paste into any Nostr client. Nothing is published as a note.",
            style = BonyType.metaDim.copy(color = BonyColors.TextMute),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = "UPLOAD A FILE",
            style = BonyType.tag.copy(color = BonyColors.Accent),
            modifier = Modifier
                .appBorder(1.dp, BonyColors.AccentDim)
                .clickable { onUpload() }
                .padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun UploadFab(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (enabled) BonyColors.Accent else BonyColors.TextMute
    Box(
        modifier = modifier
            .size(54.dp)
            .background(BonyColors.Bg.copy(alpha = 0.6f), CircleShape)
            .padding(3.dp)
            .clip(CircleShape)
            .background(if (enabled) BonyColors.Accent else BonyColors.SurfaceAlt, CircleShape)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = "upload to blossom",
            tint = if (enabled) BonyColors.Bg else tint,
            modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
private fun MessageBanner(
    message: String,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .appBorder(
                1.dp,
                if (isError) BonyColors.Danger else BonyColors.AccentDim,
            )
            .background(BonyColors.Surface)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Text(
            text = message,
            style = BonyType.meta.copy(
                color = if (isError) BonyColors.Danger else BonyColors.Text,
            ),
        )
    }
}

@Composable
private fun UploadProgressPill(
    kind: UploadKind,
    done: Int,
    total: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .appBorder(1.dp, BonyColors.AccentDim)
            .background(BonyColors.Surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(BonyColors.Accent, CircleShape),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (total > 1) {
                "uploading ${kind.label.lowercase()} ${done + 1}/$total"
            } else {
                "uploading ${kind.label.lowercase()}…"
            },
            style = BonyType.meta.copy(color = BonyColors.TextDim),
        )
    }
}

@Composable
private fun AddBlossomLinkDialog(
    adding: Boolean,
    onDismiss: () -> Unit,
    onAdd: (url: String, customName: String?) -> Unit,
) {
    val context = LocalContext.current
    var urlInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "add blossom link",
                style = BonyType.body.copy(color = BonyColors.Text),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Paste an existing Blossom URL to track it as a file in your media library.",
                    style = BonyType.meta.copy(color = BonyColors.TextMute),
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    enabled = !adding,
                    singleLine = true,
                    label = { Text("Blossom URL") },
                    placeholder = { Text("https://blossom.primal.net/<sha256>.jpg") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Text(
                        text = "paste from clipboard",
                        style = BonyType.caption.copy(color = BonyColors.Accent),
                        modifier = Modifier
                            .clickable(enabled = !adding) {
                                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                    as? android.content.ClipboardManager
                                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                if (!clip.isNullOrBlank()) urlInput = clip
                            }
                            .padding(vertical = 2.dp),
                    )
                }
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    enabled = !adding,
                    singleLine = true,
                    label = { Text("File name (optional)") },
                    placeholder = { Text("Leave blank to infer from URL") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (adding) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = BonyColors.Accent,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "checking link metadata…",
                            style = BonyType.caption.copy(color = BonyColors.TextMute),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !adding && urlInput.isNotBlank(),
                onClick = { onAdd(urlInput, nameInput.trim().takeIf { it.isNotEmpty() }) },
            ) {
                Text("add", color = BonyColors.Accent)
            }
        },
        dismissButton = {
            TextButton(enabled = !adding, onClick = onDismiss) {
                Text("cancel", color = BonyColors.TextMute)
            }
        },
    )
}

@Composable
private fun DeleteRequestDialog(
    blob: BlossomBlobEntity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BonyColors.Bg.copy(alpha = 0.88f))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
                .appBorder(1.dp, BonyColors.RuleStrong)
                .background(BonyColors.Surface)
                .clickable { /* consume: keep taps inside the panel */ }
                .padding(16.dp),
        ) {
            Text(
                text = "request delete",
                style = BonyType.body.copy(color = BonyColors.Text),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Ask ${MediaFormat.host(blob.server)} to delete “${blob.name}”? The server can refuse, and any copy someone already saved stays where it is.",
                style = BonyType.meta.copy(color = BonyColors.TextDim),
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "CANCEL",
                    style = BonyType.tag.copy(color = BonyColors.TextMute),
                    modifier = Modifier
                        .appBorder(1.dp, BonyColors.Rule)
                        .clickable { onDismiss() }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
                Text(
                    text = "DELETE",
                    style = BonyType.tag.copy(color = BonyColors.Danger),
                    modifier = Modifier
                        .appBorder(1.dp, BonyColors.Danger)
                        .clickable { onConfirm() }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

// ── helpers ──────────────────────────────────────────────────────────────────

private fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

private fun shareUrl(context: android.content.Context, url: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        context.startActivity(Intent.createChooser(send, "share Blossom link"))
    }
}
