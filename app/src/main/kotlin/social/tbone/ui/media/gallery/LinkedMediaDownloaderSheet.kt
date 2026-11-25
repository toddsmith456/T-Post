package social.tbone.ui.media.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import social.tbone.media.LinkedAudioFormat
import social.tbone.media.LinkedAudioQuality
import social.tbone.media.LinkedMediaCommandBuilder
import social.tbone.media.LinkedMediaDownloadStage
import social.tbone.media.LinkedMediaInfo
import social.tbone.media.LinkedMediaType
import social.tbone.media.LinkedVideoFormat
import social.tbone.media.LinkedVideoQuality
import social.tbone.media.MediaFormat
import social.tbone.ui.theme.BonyColors
import social.tbone.ui.theme.BonyType
import social.tbone.ui.theme.appBorder

/**
 * DBase-style linked-media downloader fitted right inside the MEDIA tab.
 *
 * Paste or share a link from any of yt-dlp's 1,750+ supported sites (YouTube,
 * X/Twitter, TikTok, Instagram, Reddit, Twitch, SoundCloud, Vimeo, Bluesky,
 * Bandcamp, Rumble, Odysee, PeerTube, Mastodon, Telegram, etc.), choose
 * Video vs Audio, container format and quality, then download and immediately
 * upload straight to Blossom.
 */
@Composable
fun LinkedMediaDownloaderSheet(
    downloadState: LinkedMediaUiState,
    servers: List<String>,
    selectedServer: String?,
    onUrlChange: (String) -> Unit,
    onProbe: (String?) -> Unit,
    onSelectMediaType: (LinkedMediaType) -> Unit,
    onSelectVideoFormat: (LinkedVideoFormat) -> Unit,
    onSelectAudioFormat: (LinkedAudioFormat) -> Unit,
    onSelectVideoQuality: (LinkedVideoQuality) -> Unit,
    onSelectAudioQuality: (LinkedAudioQuality) -> Unit,
    onSelectSpecificFormat: (String?) -> Unit,
    onSelectServer: (String?) -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onUpdateEngine: () -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val busy = downloadState.stage.isBusy
    var showExactStreams by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BonyColors.Bg.copy(alpha = 0.94f))
            .clickable { if (!busy) onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .heightIn(max = 680.dp)
                .appBorder(1.dp, BonyColors.RuleStrong)
                .background(BonyColors.Surface)
                .clickable { /* keep clicks inside panel */ }
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
        ) {
            // ── Header ───────────────────────────────────────────────────────
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Download,
                    contentDescription = null,
                    tint = BonyColors.Accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "download linked media → blossom",
                    style = BonyType.body.copy(color = BonyColors.Text),
                )
                Spacer(Modifier.weight(1f))
                if (!busy) {
                    Text(
                        text = "×",
                        style = BonyType.body.copy(color = BonyColors.TextMute),
                        modifier = Modifier
                            .clickable { onDismiss() }
                            .padding(horizontal = 6.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "YouTube, X/Twitter, TikTok, Instagram, Reddit, SoundCloud, Vimeo & 1,750+ sites via local yt-dlp + FFmpeg. Uploads straight to Blossom when finished.",
                style = BonyType.metaDim.copy(color = BonyColors.TextMute),
            )

            Spacer(Modifier.height(12.dp))

            // ── URL field + Paste + Fetch Info ───────────────────────────────
            OutlinedTextField(
                value = downloadState.url,
                onValueChange = onUrlChange,
                enabled = !busy,
                singleLine = true,
                label = { Text("Media URL", style = BonyType.caption) },
                placeholder = { Text("https://youtu.be/... or any video/audio link", style = BonyType.metaDim) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionChip(
                    label = "Paste",
                    icon = Icons.Outlined.ContentPaste,
                    enabled = !busy,
                    accent = false,
                    onClick = {
                        val pasted = clipboard.getText()?.text.orEmpty()
                        val extracted = LinkedMediaCommandBuilder.extractFirstUrl(pasted) ?: pasted.trim()
                        if (extracted.isNotBlank()) {
                            onUrlChange(extracted)
                            onProbe(extracted)
                        }
                    },
                )
                ActionChip(
                    label = if (downloadState.probing) "Fetching…" else "Fetch info",
                    icon = Icons.Outlined.Refresh,
                    enabled = !busy && downloadState.url.isNotBlank(),
                    accent = true,
                    onClick = { onProbe(null) },
                )
                Spacer(Modifier.weight(1f))
                if (downloadState.probing) {
                    CircularProgressIndicator(
                        color = BonyColors.Accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // ── Metadata preview card ────────────────────────────────────────
            downloadState.info?.let { info ->
                Spacer(Modifier.height(12.dp))
                MetadataPreviewCard(info = info)
            }

            // ── Video vs Audio toggle ────────────────────────────────────────
            Spacer(Modifier.height(14.dp))
            Text("mode", style = BonyType.caption.copy(color = BonyColors.TextMute))
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinkedMediaType.entries.forEach { type ->
                    val selected = downloadState.mediaType == type
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .appBorder(1.dp, if (selected) BonyColors.Accent else BonyColors.Rule)
                            .background(if (selected) BonyColors.AccentBg else BonyColors.SurfaceAlt)
                            .clickable(enabled = !busy) { onSelectMediaType(type) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = if (type == LinkedMediaType.VIDEO) Icons.Outlined.Movie else Icons.Outlined.Audiotrack,
                            contentDescription = null,
                            tint = if (selected) BonyColors.Accent else BonyColors.TextDim,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = type.label,
                            style = BonyType.tag.copy(
                                color = if (selected) BonyColors.Accent else BonyColors.TextDim,
                            ),
                        )
                    }
                }
            }

            // ── Output Format chips ──────────────────────────────────────────
            Spacer(Modifier.height(12.dp))
            Text("format", style = BonyType.caption.copy(color = BonyColors.TextMute))
            Spacer(Modifier.height(6.dp))
            if (downloadState.mediaType == LinkedMediaType.VIDEO) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LinkedVideoFormat.entries) { fmt ->
                        OptionChip(
                            label = fmt.label,
                            selected = downloadState.videoFormat == fmt,
                            enabled = !busy,
                            onClick = { onSelectVideoFormat(fmt) },
                        )
                    }
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LinkedAudioFormat.entries) { fmt ->
                        OptionChip(
                            label = fmt.label,
                            selected = downloadState.audioFormat == fmt,
                            enabled = !busy,
                            onClick = { onSelectAudioFormat(fmt) },
                        )
                    }
                }
            }

            // ── Quality chips ────────────────────────────────────────────────
            Spacer(Modifier.height(12.dp))
            val availableHeights = downloadState.info?.availableHeights.orEmpty()
            Text(
                text = if (downloadState.mediaType == LinkedMediaType.VIDEO) {
                    if (availableHeights.isNotEmpty()) "quality (available: ${availableHeights.take(5).joinToString("p, ")}p)"
                    else "quality"
                } else {
                    "audio quality"
                },
                style = BonyType.caption.copy(color = BonyColors.TextMute),
            )
            Spacer(Modifier.height(6.dp))
            if (downloadState.mediaType == LinkedMediaType.VIDEO) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LinkedVideoQuality.entries) { q ->
                        val available = q.maxHeight == null || availableHeights.isEmpty() || availableHeights.any { it == q.maxHeight }
                        val suffix = if (q.maxHeight != null && availableHeights.any { it == q.maxHeight }) " ✓" else ""
                        OptionChip(
                            label = "${q.label}$suffix",
                            selected = downloadState.selectedFormatId == null && downloadState.videoQuality == q,
                            enabled = !busy,
                            dimmed = !available,
                            onClick = { onSelectVideoQuality(q) },
                        )
                    }
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LinkedAudioQuality.entries) { q ->
                        OptionChip(
                            label = q.label,
                            selected = downloadState.selectedFormatId == null && downloadState.audioQuality == q,
                            enabled = !busy,
                            onClick = { onSelectAudioQuality(q) },
                        )
                    }
                }
            }

            // ── Optional exact format stream picker (when metadata probed) ───
            val matchingStreams = remember(downloadState.info, downloadState.mediaType) {
                val all = downloadState.info?.formats.orEmpty()
                if (downloadState.mediaType == LinkedMediaType.VIDEO) {
                    // The 720p ceiling applies to hand-picked streams too, so
                    // taller ones are not offered at all.
                    all.filter { it.hasVideo && (it.height ?: 0) <= LinkedVideoQuality.MAX_SUPPORTED_HEIGHT }
                        .take(12)
                } else {
                    all.filter { it.hasAudio && !it.hasVideo }.ifEmpty { all.filter { it.hasAudio } }.take(12)
                }
            }
            if (matchingStreams.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (showExactStreams) "hide exact streams ↑" else "choose exact stream (${matchingStreams.size}) ↓",
                    style = BonyType.caption.copy(color = BonyColors.Accent),
                    modifier = Modifier
                        .clickable(enabled = !busy) { showExactStreams = !showExactStreams }
                        .padding(vertical = 2.dp),
                )
                if (showExactStreams) {
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            OptionChip(
                                label = "Auto",
                                selected = downloadState.selectedFormatId == null,
                                enabled = !busy,
                                onClick = { onSelectSpecificFormat(null) },
                            )
                        }
                        items(matchingStreams, key = { it.formatId }) { opt ->
                            OptionChip(
                                label = opt.displayLabel,
                                selected = downloadState.selectedFormatId == opt.formatId,
                                enabled = !busy,
                                onClick = { onSelectSpecificFormat(opt.formatId) },
                            )
                        }
                    }
                }
            }

            // ── Target Blossom server ────────────────────────────────────────
            Spacer(Modifier.height(12.dp))
            Text("upload target (blossom)", style = BonyType.caption.copy(color = BonyColors.TextMute))
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    OptionChip(
                        label = "AUTO",
                        selected = selectedServer == null,
                        enabled = !busy,
                        onClick = { onSelectServer(null) },
                    )
                }
                items(servers) { server ->
                    OptionChip(
                        label = MediaFormat.host(server),
                        selected = server == selectedServer,
                        enabled = !busy,
                        onClick = { onSelectServer(server) },
                    )
                }
            }

            // ── Live progress / status banner ────────────────────────────────
            if (downloadState.stage !is LinkedMediaDownloadStage.Idle) {
                Spacer(Modifier.height(12.dp))
                StageStatusBox(stage = downloadState.stage)
            }

            // ── Primary CTA / Cancel ─────────────────────────────────────────
            Spacer(Modifier.height(14.dp))
            if (busy) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appBorder(1.dp, BonyColors.RuleStrong)
                        .background(BonyColors.SurfaceAlt)
                        .clickable { onCancelDownload() }
                        .padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Cancel download",
                        style = BonyType.tag.copy(color = BonyColors.Text),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appBorder(1.dp, BonyColors.Accent)
                        .background(BonyColors.AccentBg)
                        .clickable(enabled = downloadState.url.isNotBlank()) { onStartDownload() }
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudUpload,
                        contentDescription = null,
                        tint = if (downloadState.url.isNotBlank()) BonyColors.Accent else BonyColors.TextMute,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Download & Upload to Blossom",
                        style = BonyType.tag.copy(
                            color = if (downloadState.url.isNotBlank()) BonyColors.Accent else BonyColors.TextMute,
                        ),
                    )
                }
            }

            // ── Engine self-update footer ────────────────────────────────────
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (downloadState.updatingEngine) "updating yt-dlp…" else "update yt-dlp engine →",
                    style = BonyType.caption.copy(
                        color = if (downloadState.updatingEngine || busy) BonyColors.TextMute else BonyColors.TextDim,
                    ),
                    modifier = Modifier
                        .clickable(enabled = !downloadState.updatingEngine && !busy) { onUpdateEngine() }
                        .padding(vertical = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                downloadState.engineMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = BonyType.caption.copy(color = BonyColors.TextMute),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetadataPreviewCard(info: LinkedMediaInfo) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .appBorder(1.dp, BonyColors.Rule)
            .background(BonyColors.SurfaceAlt)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!info.thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(info.thumbnailUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = info.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 72.dp, height = 54.dp)
                    .appBorder(1.dp, BonyColors.Rule),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = info.title,
                style = BonyType.tag.copy(color = BonyColors.Text),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            val meta = listOfNotNull(
                info.providerName.takeIf { it.isNotBlank() },
                info.uploader.takeIf { it.isNotBlank() },
                info.formattedDuration,
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = BonyType.metaDim.copy(color = BonyColors.TextMute),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StageStatusBox(stage: LinkedMediaDownloadStage) {
    val isErr = stage is LinkedMediaDownloadStage.Error
    val border = if (isErr) BonyColors.Accent else BonyColors.RuleStrong
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .appBorder(1.dp, border)
            .background(BonyColors.SurfaceAlt)
            .padding(10.dp),
    ) {
        when (stage) {
            is LinkedMediaDownloadStage.Initializing -> {
                Text(stage.detail, style = BonyType.caption.copy(color = BonyColors.TextDim))
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    color = BonyColors.Accent,
                    trackColor = BonyColors.Rule,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is LinkedMediaDownloadStage.Probing -> {
                Text(stage.detail, style = BonyType.caption.copy(color = BonyColors.TextDim))
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    color = BonyColors.Accent,
                    trackColor = BonyColors.Rule,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is LinkedMediaDownloadStage.Downloading -> {
                Text(stage.detail, style = BonyType.caption.copy(color = BonyColors.Text))
                Spacer(Modifier.height(6.dp))
                if (stage.progressPercent >= 0f) {
                    LinearProgressIndicator(
                        progress = { (stage.progressPercent / 100f).coerceIn(0f, 1f) },
                        color = BonyColors.Accent,
                        trackColor = BonyColors.Rule,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(
                        color = BonyColors.Accent,
                        trackColor = BonyColors.Rule,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            is LinkedMediaDownloadStage.UploadingToBlossom -> {
                Text(
                    text = "Uploading ${stage.filename} to Blossom…",
                    style = BonyType.caption.copy(color = BonyColors.Accent),
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    color = BonyColors.Accent,
                    trackColor = BonyColors.Rule,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is LinkedMediaDownloadStage.Done -> {
                Text(
                    text = "Uploaded ${stage.filename} · link copied to clipboard",
                    style = BonyType.caption.copy(color = BonyColors.Text),
                )
            }
            is LinkedMediaDownloadStage.Error -> {
                Text(
                    text = stage.message,
                    style = BonyType.caption.copy(color = BonyColors.Accent),
                )
            }
            LinkedMediaDownloadStage.Idle -> Unit
        }
    }
}

@Composable
private fun OptionChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    dimmed: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .appBorder(1.dp, if (selected) BonyColors.Accent else BonyColors.Rule)
            .background(if (selected) BonyColors.AccentBg else BonyColors.SurfaceAlt)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = BonyType.tag.copy(
                color = when {
                    selected -> BonyColors.Accent
                    dimmed || !enabled -> BonyColors.TextMute
                    else -> BonyColors.TextDim
                },
            ),
        )
    }
}

@Composable
private fun ActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    accent: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .appBorder(1.dp, if (accent && enabled) BonyColors.Accent else BonyColors.Rule)
            .background(if (accent && enabled) BonyColors.AccentBg else BonyColors.SurfaceAlt)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (accent && enabled) BonyColors.Accent else BonyColors.TextDim,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = BonyType.tag.copy(
                color = when {
                    !enabled -> BonyColors.TextMute
                    accent -> BonyColors.Accent
                    else -> BonyColors.TextDim
                },
            ),
        )
    }
}
