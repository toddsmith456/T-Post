package social.tbone.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import social.tbone.bridge.FacebookBridgeBackupCrypto
import social.tbone.media.LinkedAudioFormat
import social.tbone.media.LinkedAudioQuality
import social.tbone.media.LinkedMediaDownloadRequest
import social.tbone.media.LinkedMediaDownloadStage
import social.tbone.media.LinkedMediaInfo
import social.tbone.media.LinkedMediaType
import social.tbone.media.LinkedVideoFormat
import social.tbone.media.LinkedVideoQuality
import social.tbone.nostr.Nip19
import social.tbone.platform.desktop.DesktopAppStateData
import social.tbone.platform.desktop.DesktopDownloaderAvailability
import social.tbone.platform.desktop.DesktopScheduledNoteRecord
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val BgDark = Color(0xFF0D0E11)
private val CardDark = Color(0xFF16181F)
private val BorderDark = Color(0xFF272A35)
private val AccentCoral = Color(0xFFE05A47)
private val GreenOk = Color(0xFF5AD47A)
private val TextPrimary = Color(0xFFE8EAF0)
private val TextMute = Color(0xFF8F95A6)

private val TPostDarkScheme = darkColorScheme(
    primary = AccentCoral,
    background = BgDark,
    surface = CardDark,
    onPrimary = Color.White,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
)

private val TimeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    .withZone(ZoneId.systemDefault())

private fun copyToClipboard(text: String) {
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}

private fun pickLocalFile(title: String, saveMode: Boolean = false, defaultName: String? = null): File? {
    val dialog = FileDialog(null as Frame?, title, if (saveMode) FileDialog.SAVE else FileDialog.LOAD)
    if (defaultName != null) dialog.file = defaultName
    dialog.isVisible = true
    val dir = dialog.directory ?: return null
    val name = dialog.file ?: return null
    return File(dir, name)
}

@Composable
fun TPostDesktopApp(
    controller: DesktopAppController,
    appVersion: String,
) {
    val engine = controller.engine
    val scope = rememberCoroutineScope()

    var state by remember { mutableStateOf(controller.snapshot()) }
    var unlocked by remember { mutableStateOf(!state.security.pinEnabled) }
    var decoyMode by remember { mutableStateOf(false) }

    var selectedTab by remember { mutableIntStateOf(0) }
    var toolsSubTab by remember { mutableIntStateOf(0) }
    var torStatus by remember { mutableStateOf(engine.detectTor()) }
    var statusBanner by remember { mutableStateOf("Ready · persisted at ${controller.storagePaths.dataDir}") }

    fun refresh(msg: String? = null) {
        state = controller.snapshot()
        if (msg != null) statusBanner = msg
    }

    MaterialTheme(colorScheme = TPostDarkScheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
            if (!unlocked && state.security.pinEnabled) {
                if (decoyMode) {
                    DecoyNotesView(
                        state = state,
                        onSave = { title, body -> engine.upsertDecoyNote(title = title, body = body); refresh() },
                        onDelete = { id -> engine.deleteDecoyNote(id); refresh() },
                        onBackToPin = { decoyMode = false },
                    )
                } else {
                    PinLockGate(
                        onVerify = { pin ->
                            if (engine.verifyPin(pin)) {
                                unlocked = true
                                engine.checkInDeadManSwitch()
                                refresh("Unlocked · Dead Man's Switch checked in")
                                true
                            } else false
                        },
                        onOpenDecoy = { decoyMode = true },
                    )
                }
                return@Surface
            }

            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("T-POST DESKTOP", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = TextPrimary)
                        val activeAcct = state.accounts.firstOrNull { it.pubkeyHex == state.activePubkeyHex }
                        Text("v$appVersion · ${activeAcct?.npub?.take(20)?.plus("…") ?: "no account"} · ${state.relays.size} relays", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextMute)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val torLabel = when {
                            torStatus != null -> "TOR: ${torStatus!!.host}:${torStatus!!.port}" + if (state.security.torRequired) " (LOCKED)" else ""
                            state.security.torRequired -> "TOR KILL-SWITCH ACTIVE (NO PROXY)"
                            else -> "TOR: off"
                        }
                        Text(torLabel, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = when { torStatus != null -> GreenOk; state.security.torRequired -> AccentCoral; else -> TextMute })
                        if (state.security.pinEnabled) {
                            OutlinedButton(onClick = { unlocked = false }) { Text("Lock", fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                        }
                    }
                }

                TabRow(selectedTabIndex = selectedTab, containerColor = CardDark, contentColor = AccentCoral) {
                    listOf("MEDIA", "TOOLS", "SETTINGS").forEachIndexed { idx, title ->
                        Tab(selected = selectedTab == idx, onClick = { selectedTab = idx }, text = { Text(title, fontFamily = FontFamily.Monospace, fontSize = 13.sp) })
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
                    when (selectedTab) {
                        0 -> MediaTab(
                            state = state,
                            downloaderTools = remember { engine.detectDownloaderTools() },
                            onProbeLinkedMedia = { url -> engine.probeLinkedMedia(url) },
                            onDownloadLinkedMedia = { req, onStage ->
                                statusBanner = "Downloading linked media…"
                                scope.launch {
                                    runCatching {
                                        engine.downloadLinkedMediaAndUpload(req) { stage ->
                                            onStage(stage)
                                            when (stage) {
                                                is LinkedMediaDownloadStage.Downloading -> statusBanner = stage.detail
                                                is LinkedMediaDownloadStage.UploadingToBlossom -> statusBanner = "Uploading ${stage.filename} to Blossom…"
                                                else -> Unit
                                            }
                                        }
                                    }.onSuccess { blob ->
                                        copyToClipboard(blob.url)
                                        onStage(LinkedMediaDownloadStage.Done(blob.url, blob.filename, blob.server))
                                        refresh("Downloaded & uploaded ${blob.filename} → ${blob.server} (link copied)")
                                    }.onFailure { err ->
                                        onStage(LinkedMediaDownloadStage.Error(err.message ?: "Download failed"))
                                        refresh("Download error: ${err.message}")
                                    }
                                }
                            },
                            onUploadFile = { file, preferred ->
                                statusBanner = "Uploading ${file.name} to Blossom…"
                                scope.launch {
                                    runCatching { engine.uploadFileToBlossom(file, preferred) }
                                        .onSuccess { blob -> refresh("Uploaded ${blob.filename} → ${blob.server}") }
                                        .onFailure { err -> refresh("Upload failed: ${err.message}") }
                                }
                            },
                            onAddLink = { url, name ->
                                val added = engine.addBlossomLink(url, name.ifBlank { null })
                                if (added != null) refresh("Added Blossom link: ${added.filename}") else refresh("Invalid Blossom or media URL")
                            },
                            onSyncList = { server ->
                                statusBanner = "Syncing Blossom /list from $server…"
                                scope.launch {
                                    runCatching { engine.syncBlossomList(server) }
                                        .onSuccess { n -> refresh("Synced $n new blob(s) from $server") }
                                        .onFailure { err -> refresh("Sync failed: ${err.message}") }
                                }
                            },
                            onMirror = { sha, target ->
                                statusBanner = "Mirroring ${sha.take(12)}… to $target…"
                                scope.launch {
                                    runCatching { engine.mirrorBlob(sha, target) }
                                        .onSuccess { refresh("Mirrored ${sha.take(12)}… to $target") }
                                        .onFailure { err -> refresh("Mirror failed: ${err.message}") }
                                }
                            },
                            onDelete = { sha, remote ->
                                scope.launch {
                                    runCatching { engine.deleteBlob(sha, removeFromServer = remote) }
                                        .onSuccess { ok -> refresh(if (remote && ok) "Deleted locally and from server" else "Removed from library") }
                                        .onFailure { err -> refresh("Delete failed: ${err.message}") }
                                }
                            },
                            onCopyUrl = { url -> copyToClipboard(url); statusBanner = "Copied URL to clipboard" },
                        )

                        1 -> ToolsTab(
                            state = state,
                            subTab = toolsSubTab,
                            onSelectSubTab = { toolsSubTab = it },
                            onAddBridge = { url, includeSource, intervalMin ->
                                runCatching { engine.addBridge(url, includeSourceLink = includeSource, pollIntervalMinutes = intervalMin) }
                                    .onSuccess { b -> refresh("Added ${b.platform.displayName} bridge: ${b.handle}") }
                                    .onFailure { err -> refresh("Bridge error: ${err.message}") }
                            },
                            onSyncBridge = { id ->
                                statusBanner = "Syncing bridge $id…"
                                scope.launch {
                                    val res = engine.syncBridgeNow(id)
                                    val err = res.error
                                    if (err != null) refresh("Sync error: $err")
                                    else refresh("Synced ${res.platform.displayName}: ${res.publishedPosts} published, ${res.skippedAlreadySynced} skipped")
                                }
                            },
                            onToggleBridge = { id, enabled -> engine.toggleBridge(id, enabled); refresh(if (enabled) "Bridge enabled" else "Bridge paused") },
                            onRemoveBridge = { id -> engine.removeBridge(id); refresh("Bridge removed") },
                            onExportBridge = { id, passphrase, destFile ->
                                runCatching { destFile.writeBytes(engine.exportBridgeBackup(id, passphrase)) }
                                    .onSuccess { refresh("Exported encrypted backup to ${destFile.name}") }
                                    .onFailure { err -> refresh("Export failed: ${err.message}") }
                            },
                            onImportBridge = { file, passphrase ->
                                runCatching { engine.importBridgeBackup(file.readBytes(), passphrase) }
                                    .onSuccess { b -> refresh("Restored ${b.platform.displayName} bridge (${b.syncedPostCount} posts)") }
                                    .onFailure { err -> refresh("Import failed: ${err.message}") }
                            },
                            onComposeNote = { text, mediaUrl, cw, tags, pollOn, pollOpts, pollMulti, delayMin, isDms ->
                                runCatching {
                                    val nowSec = System.currentTimeMillis() / 1000L
                                    engine.composeScheduledNote(
                                        content = text,
                                        mediaUrls = mediaUrl.lines().map { it.trim() }.filter { it.isNotEmpty() },
                                        contentWarning = cw,
                                        extraHashtags = tags.split(",", " ").map { it.trim() }.filter { it.isNotEmpty() },
                                        pollEnabled = pollOn,
                                        pollOptions = pollOpts,
                                        pollMultiple = pollMulti,
                                        scheduledForSec = nowSec + delayMin.coerceAtLeast(1) * 60L,
                                        isDms = isDms,
                                    )
                                }.onSuccess { refresh(if (isDms) "Queued Dead Man's Switch note" else "Scheduled note queued") }
                                    .onFailure { err -> refresh("Compose error: ${err.message}") }
                            },
                            onPublishNoteNow = { id ->
                                statusBanner = "Publishing note $id to relays…"
                                scope.launch {
                                    runCatching { engine.publishScheduledNoteNow(id) }
                                        .onSuccess { rep -> refresh(if (rep.succeeded) "Published (${rep.acceptedRelays.size} relays accepted)" else "Publish failed") }
                                        .onFailure { err -> refresh("Publish error: ${err.message}") }
                                }
                            },
                            onCancelNote = { id -> engine.cancelScheduledNote(id); refresh("Cancelled note") },
                            onDeleteNote = { id -> engine.deleteScheduledNote(id); refresh("Deleted note") },
                            onArmDms = { enabled, hours, hidden -> engine.armDeadManSwitch(enabled, hours, hidden); refresh(if (enabled) "Dead Man's Switch armed (${hours}h)" else "Dead Man's Switch disarmed") },
                            onCheckInDms = { engine.checkInDeadManSwitch(); refresh("Dead Man's Switch timer reset") },
                        )

                        2 -> SettingsTab(
                            state = state,
                            onGenerateAccount = { label -> val a = engine.generateAccount(label); refresh("Generated ${a.npub.take(20)}…") },
                            onImportNsec = { key, label -> runCatching { engine.importPrivateKey(key, label) }.onSuccess { a -> refresh("Imported ${a.npub.take(20)}…") }.onFailure { err -> refresh("Import error: ${err.message}") } },
                            onSelectAccount = { pub -> engine.setActiveAccount(pub); refresh("Switched active account") },
                            onCopyNpub = { npub -> copyToClipboard(npub); statusBanner = "Copied npub to clipboard" },
                            onCopyNsec = { pub -> runCatching { engine.exportNsec(pub) }.onSuccess { nsec -> copyToClipboard(nsec); statusBanner = "Copied nsec to clipboard" }.onFailure { err -> refresh("Export error: ${err.message}") } },
                            onSelfSign = { pub -> scope.launch { engine.runSchnorrSelfCheck(pub).onSuccess { id -> refresh("BIP-340 Schnorr self-sign OK (${id.take(12)}…)") }.onFailure { err -> refresh("Self-sign failed: ${err.message}") } } },
                            onRemoveAccount = { pub -> engine.removeAccount(pub); refresh("Removed account") },
                            onAddRelay = { url -> runCatching { engine.addRelay(url) }.onSuccess { refresh("Added relay $url") }.onFailure { err -> refresh("Relay error: ${err.message}") } },
                            onRemoveRelay = { url -> engine.removeRelay(url); refresh("Removed relay $url") },
                            onResetRelays = { engine.resetRelays(); refresh("Reset relays to defaults") },
                            onAddBlossom = { url -> runCatching { engine.addBlossomServer(url) }.onSuccess { refresh("Added Blossom server $url") }.onFailure { err -> refresh("Server error: ${err.message}") } },
                            onSetDefaultBlossom = { url -> engine.setDefaultBlossomServer(url); refresh("Default Blossom server: $url") },
                            onRemoveBlossom = { url -> engine.removeBlossomServer(url); refresh("Removed Blossom server") },
                            onPublishBlossomList = {
                                statusBanner = "Publishing BUD-03 kind 10063 Blossom server list…"
                                scope.launch {
                                    runCatching { engine.publishBlossomServerList() }
                                        .onSuccess { rep -> refresh(if (rep.succeeded) "Published kind 10063 to ${rep.acceptedRelays.size} relays" else "Failed to publish kind 10063") }
                                        .onFailure { err -> refresh("Publish error: ${err.message}") }
                                }
                            },
                            onSaveTor = { req, host, port -> engine.setTorConfig(req, host, port); torStatus = engine.detectTor(); refresh(if (req) "Tor kill-switch enabled ($host:$port)" else "Tor optional") },
                            onProbeTor = { torStatus = engine.detectTor(); refresh(torStatus?.let { "Tor detected at ${it.host}:${it.port}" } ?: "No local Tor proxy on 9050/9150/8118") },
                            onSetPin = { pin -> runCatching { engine.setPin(pin) }.onSuccess { refresh("PBKDF2 PIN Lock enabled") }.onFailure { err -> refresh("PIN error: ${err.message}") } },
                            onClearPin = { engine.clearPin(); refresh("PIN Lock disabled") },
                            onSaveDecoy = { title, body -> engine.upsertDecoyNote(title = title, body = body); refresh("Saved decoy note") },
                            onDeleteDecoy = { id -> engine.deleteDecoyNote(id); refresh("Deleted decoy note") },
                            onDuressWipe = { engine.duressWipeAll(); unlocked = true; refresh("Duress Wipe complete") },
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(statusBanner, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextMute)
                }
            }
        }
    }
}

@Composable
private fun PinLockGate(onVerify: (String) -> Boolean, onOpenDecoy: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("T-POST LOCKED", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = AccentCoral)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = pin, onValueChange = { pin = it; err = "" }, singleLine = true, label = { Text("Enter PIN") })
        if (err.isNotEmpty()) { Spacer(Modifier.height(6.dp)); Text(err, color = AccentCoral, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { if (!onVerify(pin)) err = "Incorrect PIN" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Unlock", fontFamily = FontFamily.Monospace) }
            OutlinedButton(onClick = onOpenDecoy) { Text("Notes", fontFamily = FontFamily.Monospace) }
        }
    }
}

@Composable
private fun DecoyNotesView(state: DesktopAppStateData, onSave: (String, String) -> Unit, onDelete: (String) -> Unit, onBackToPin: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState())) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("NOTES", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = TextPrimary)
            OutlinedButton(onClick = onBackToPin) { Text("Lock", fontFamily = FontFamily.Monospace) }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = title, onValueChange = { title = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title") })
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = body, onValueChange = { body = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Note") })
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onSave(title, body); title = ""; body = "" }) { Text("Save Note") }
        Spacer(Modifier.height(16.dp))
        state.security.decoyNotes.forEach { n ->
            SectionCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(n.title, fontWeight = FontWeight.Bold, color = TextPrimary)
                    OutlinedButton(onClick = { onDelete(n.id) }) { Text("Delete", fontSize = 11.sp) }
                }
                Text(n.body, color = TextMute, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun MediaTab(
    state: DesktopAppStateData,
    downloaderTools: DesktopDownloaderAvailability,
    onProbeLinkedMedia: suspend (String) -> LinkedMediaInfo,
    onDownloadLinkedMedia: (LinkedMediaDownloadRequest, (LinkedMediaDownloadStage) -> Unit) -> Unit,
    onUploadFile: (File, String?) -> Unit,
    onAddLink: (String, String) -> Unit,
    onSyncList: (String) -> Unit,
    onMirror: (String, String) -> Unit,
    onDelete: (String, Boolean) -> Unit,
    onCopyUrl: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var linkUrl by remember { mutableStateOf("") }
    var linkName by remember { mutableStateOf("") }
    var mirrorServer by remember { mutableStateOf(state.blossomServers.firstOrNull { it != state.defaultBlossomServer } ?: state.defaultBlossomServer) }

    // Linked Media Downloader state (yt-dlp + FFmpeg → immediate Blossom upload)
    var dlUrl by remember { mutableStateOf("") }
    var dlMediaType by remember { mutableStateOf(LinkedMediaType.VIDEO) }
    var dlVideoFormat by remember { mutableStateOf(LinkedVideoFormat.MP4) }
    var dlAudioFormat by remember { mutableStateOf(LinkedAudioFormat.MP3) }
    var dlVideoQuality by remember { mutableStateOf(LinkedVideoQuality.BEST) }
    var dlAudioQuality by remember { mutableStateOf(LinkedAudioQuality.BEST) }
    var dlInfo by remember { mutableStateOf<LinkedMediaInfo?>(null) }
    var dlStage by remember { mutableStateOf<LinkedMediaDownloadStage>(LinkedMediaDownloadStage.Idle) }
    var dlProbing by remember { mutableStateOf(false) }

    SectionTitle("BLOSSOM MEDIA UPLOAD & SYNC")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { scope.launch { val chosen = withContext(Dispatchers.IO) { pickLocalFile("Upload File to Blossom") }; if (chosen != null) onUploadFile(chosen, state.defaultBlossomServer) } }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) {
            Text("Upload File…", fontFamily = FontFamily.Monospace)
        }
        OutlinedButton(onClick = { onSyncList(state.defaultBlossomServer) }) {
            Text("Sync /list (${state.defaultBlossomServer.removePrefix("https://")})", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("DOWNLOAD LINKED MEDIA → BLOSSOM (YOUTUBE, X, TIKTOK, INSTAGRAM, SOUNDCLOUD & 1,750+ SITES)")
    SectionCard {
        val toolLabel = if (downloaderTools.hasYtDlp) {
            "Engine: yt-dlp ${downloaderTools.ytDlpVersion ?: "OK"}" +
                if (downloaderTools.hasFfmpeg) " + FFmpeg OK" else " (install ffmpeg for MP3/MP4 merging)"
        } else {
            downloaderTools.installHint
        }
        Text(toolLabel, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = if (downloaderTools.hasYtDlp) GreenOk else TextMute)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = dlUrl,
                onValueChange = { dlUrl = it; dlInfo = null },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Paste any YouTube, X, TikTok, Instagram, Reddit, SoundCloud, Vimeo, or direct media URL", fontSize = 12.sp) },
            )
            OutlinedButton(
                enabled = !dlProbing && !dlStage.isBusy && dlUrl.isNotBlank(),
                onClick = {
                    dlProbing = true
                    dlStage = LinkedMediaDownloadStage.Probing()
                    scope.launch {
                        runCatching { onProbeLinkedMedia(dlUrl) }
                            .onSuccess { info -> dlInfo = info; dlStage = LinkedMediaDownloadStage.Idle }
                            .onFailure { err -> dlStage = LinkedMediaDownloadStage.Error(err.message ?: "Probe failed") }
                        dlProbing = false
                    }
                },
            ) {
                Text(if (dlProbing) "Fetching…" else "Fetch Info", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
        dlInfo?.let { info ->
            Spacer(Modifier.height(8.dp))
            Text("${info.title} [${info.providerName}]", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextPrimary)
            val meta = listOfNotNull(
                info.uploader.takeIf { it.isNotBlank() },
                info.formattedDuration,
                info.availableHeights.takeIf { it.isNotEmpty() }?.let { "heights: ${it.take(5).joinToString("p, ")}p" },
            ).joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMute)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mode:", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMute)
            LinkedMediaType.entries.forEach { t ->
                if (dlMediaType == t) Button(onClick = { dlMediaType = t }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text(t.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                else OutlinedButton(onClick = { dlMediaType = t }) { Text(t.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            }
            Spacer(Modifier.width(8.dp))
            Text("Format:", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMute)
            if (dlMediaType == LinkedMediaType.VIDEO) {
                LinkedVideoFormat.entries.forEach { f ->
                    if (dlVideoFormat == f) Button(onClick = { dlVideoFormat = f }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text(f.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                    else OutlinedButton(onClick = { dlVideoFormat = f }) { Text(f.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                }
            } else {
                LinkedAudioFormat.entries.forEach { f ->
                    if (dlAudioFormat == f) Button(onClick = { dlAudioFormat = f }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text(f.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                    else OutlinedButton(onClick = { dlAudioFormat = f }) { Text(f.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Quality:", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMute)
            if (dlMediaType == LinkedMediaType.VIDEO) {
                LinkedVideoQuality.entries.forEach { q ->
                    if (dlVideoQuality == q) Button(onClick = { dlVideoQuality = q }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text(q.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                    else OutlinedButton(onClick = { dlVideoQuality = q }) { Text(q.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                }
            } else {
                LinkedAudioQuality.entries.forEach { q ->
                    if (dlAudioQuality == q) Button(onClick = { dlAudioQuality = q }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text(q.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                    else OutlinedButton(onClick = { dlAudioQuality = q }) { Text(q.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !dlStage.isBusy && dlUrl.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentCoral),
                onClick = {
                    val req = LinkedMediaDownloadRequest(
                        url = dlUrl.trim(),
                        mediaType = dlMediaType,
                        videoFormat = dlVideoFormat,
                        audioFormat = dlAudioFormat,
                        videoQuality = dlVideoQuality,
                        audioQuality = dlAudioQuality,
                        targetBlossomServer = state.defaultBlossomServer,
                    )
                    onDownloadLinkedMedia(req) { s -> dlStage = s }
                },
            ) {
                Text(if (dlStage.isBusy) "Working…" else "Download & Upload to Blossom", fontFamily = FontFamily.Monospace)
            }
            val stageMsg = when (val s = dlStage) {
                is LinkedMediaDownloadStage.Downloading -> s.detail
                is LinkedMediaDownloadStage.UploadingToBlossom -> "Uploading ${s.filename} to Blossom…"
                is LinkedMediaDownloadStage.Done -> "Uploaded ${s.filename} (link copied)"
                is LinkedMediaDownloadStage.Error -> "Error: ${s.message}"
                is LinkedMediaDownloadStage.Probing -> s.detail
                is LinkedMediaDownloadStage.Initializing -> s.detail
                LinkedMediaDownloadStage.Idle -> ""
            }
            if (stageMsg.isNotBlank()) {
                Text(stageMsg, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = if (dlStage is LinkedMediaDownloadStage.Error) AccentCoral else GreenOk)
            }
        }
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("ADD EXTERNAL BLOSSOM LINK")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = linkUrl, onValueChange = { linkUrl = it }, modifier = Modifier.weight(2f), singleLine = true, placeholder = { Text("https://blossom.primal.net/<64-hex-sha256>.jpg", fontSize = 12.sp) })
        OutlinedTextField(value = linkName, onValueChange = { linkName = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Optional filename", fontSize = 12.sp) })
        Button(onClick = { onAddLink(linkUrl, linkName); linkUrl = ""; linkName = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Add Link", fontFamily = FontFamily.Monospace) }
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("MEDIA LIBRARY (${state.mediaBlobs.size})")
    if (state.mediaBlobs.isEmpty()) {
        Text("No Blossom media yet.", color = TextMute, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    } else {
        OutlinedTextField(value = mirrorServer, onValueChange = { mirrorServer = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Target server for Mirror (BUD-04)") })
        Spacer(Modifier.height(10.dp))
        state.mediaBlobs.forEach { blob ->
            SectionCard {
                Text("${blob.filename} [${blob.source}]", fontFamily = FontFamily.Monospace, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("${blob.mime} · ${blob.sizeBytes} bytes · ${blob.server}", fontFamily = FontFamily.Monospace, color = TextMute, fontSize = 11.sp)
                Text(blob.url, fontFamily = FontFamily.Monospace, color = TextMute, fontSize = 11.sp)
                if (blob.mirrors.isNotEmpty()) Text("Mirrors (${blob.mirrors.size}): ${blob.mirrors.joinToString(", ")}", fontFamily = FontFamily.Monospace, color = GreenOk, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onCopyUrl(blob.url) }) { Text("Copy URL", fontSize = 11.sp) }
                    OutlinedButton(onClick = { onMirror(blob.sha256, mirrorServer) }) { Text("Mirror", fontSize = 11.sp) }
                    OutlinedButton(onClick = { onDelete(blob.sha256, false) }) { Text("Remove Local", fontSize = 11.sp) }
                    OutlinedButton(onClick = { onDelete(blob.sha256, true) }) { Text("Delete Remote", fontSize = 11.sp, color = AccentCoral) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ToolsTab(
    state: DesktopAppStateData,
    subTab: Int,
    onSelectSubTab: (Int) -> Unit,
    onAddBridge: (String, Boolean, Int) -> Unit,
    onSyncBridge: (String) -> Unit,
    onToggleBridge: (String, Boolean) -> Unit,
    onRemoveBridge: (String) -> Unit,
    onExportBridge: (String, String, File) -> Unit,
    onImportBridge: (File, String) -> Unit,
    onComposeNote: (String, String, String, String, Boolean, List<String>, Boolean, Long, Boolean) -> Unit,
    onPublishNoteNow: (String) -> Unit,
    onCancelNote: (String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onArmDms: (Boolean, Int, Boolean) -> Unit,
    onCheckInDms: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            "SOCIAL BRIDGES (${state.bridges.size})",
            "SCHEDULED NOTES (${state.scheduledNotes.count { !it.isDms && it.status == DesktopScheduledNoteRecord.STATUS_PENDING }})",
            if (state.deadManSwitch.hidden) "DEAD MAN'S SWITCH" else "DEAD MAN'S SWITCH (${if (state.deadManSwitch.enabled) "ARMED" else "OFF"})",
        ).forEachIndexed { idx, label ->
            if (subTab == idx) Button(onClick = { onSelectSubTab(idx) }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text(label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            else OutlinedButton(onClick = { onSelectSubTab(idx) }) { Text(label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
        }
    }
    Spacer(Modifier.height(16.dp))

    when (subTab) {
        0 -> {
            var bridgeUrl by remember { mutableStateOf("") }
            var includeSource by remember { mutableStateOf(false) }
            var pollMin by remember { mutableStateOf("60") }
            var backupPass by remember { mutableStateOf("") }

            SectionTitle("ADD SOCIAL BRIDGE (FACEBOOK · BLUESKY · MASTODON · TELEGRAM)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = bridgeUrl, onValueChange = { bridgeUrl = it }, modifier = Modifier.weight(2f), singleLine = true, placeholder = { Text("https://bsky.app/profile/handle · https://t.me/channel · newsletter.substack.com · myspace.com/tom", fontSize = 12.sp) })
                OutlinedTextField(value = pollMin, onValueChange = { pollMin = it }, modifier = Modifier.width(96.dp), singleLine = true, label = { Text("Min") })
                Button(onClick = { onAddBridge(bridgeUrl, includeSource, pollMin.toIntOrNull() ?: 60); bridgeUrl = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Add", fontFamily = FontFamily.Monospace) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeSource, onCheckedChange = { includeSource = it })
                    Text("Append source link", color = TextMute, fontSize = 12.sp)
                }
                OutlinedTextField(value = backupPass, onValueChange = { backupPass = it }, modifier = Modifier.width(240.dp), singleLine = true, placeholder = { Text("Backup passphrase (8+ chars)", fontSize = 11.sp) })
                OutlinedButton(onClick = { scope.launch { val file = withContext(Dispatchers.IO) { pickLocalFile("Import .tpost-bridge Backup") }; if (file != null) onImportBridge(file, backupPass) } }) { Text("Import .tpost-bridge", fontSize = 11.sp) }
            }
            Spacer(Modifier.height(14.dp))
            state.bridges.forEach { b ->
                SectionCard {
                    val npub = runCatching { Nip19.hexToNpub(b.nostrPubkeyHex) }.getOrDefault(b.nostrPubkeyHex)
                    Text("${b.platform.displayName.uppercase()} · ${b.displayName} (${if (b.enabled) "ACTIVE" else "PAUSED"})", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 13.sp)
                    Text("Source: ${b.canonicalUrl} · every ${b.pollIntervalMinutes}m · ${b.syncedPostCount} synced", fontFamily = FontFamily.Monospace, color = TextMute, fontSize = 11.sp)
                    Text("Bridge npub: ${npub.take(28)}…", fontFamily = FontFamily.Monospace, color = TextMute, fontSize = 11.sp)
                    b.lastStatus?.let { Text("Last sync: $it", fontFamily = FontFamily.Monospace, color = GreenOk, fontSize = 11.sp) }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onSyncBridge(b.id) }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Sync Now", fontSize = 11.sp) }
                        OutlinedButton(onClick = { onToggleBridge(b.id, !b.enabled) }) { Text(if (b.enabled) "Pause" else "Resume", fontSize = 11.sp) }
                        OutlinedButton(onClick = { scope.launch { val s = FacebookBridgeBackupCrypto.suggestedFileName(b.displayName, b.platform); val f = withContext(Dispatchers.IO) { pickLocalFile("Export .tpost-bridge Backup", saveMode = true, defaultName = s) }; if (f != null) onExportBridge(b.id, backupPass, f) } }) { Text("Export Backup", fontSize = 11.sp) }
                        OutlinedButton(onClick = { onRemoveBridge(b.id) }) { Text("Delete", fontSize = 11.sp, color = AccentCoral) }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        1 -> NoteComposerSection(false, state.scheduledNotes.filter { !it.isDms }, onComposeNote, onPublishNoteNow, onCancelNote, onDeleteNote)
        2 -> {
            val dms = state.deadManSwitch
            var hoursText by remember(dms.intervalHours) { mutableStateOf(dms.intervalHours.toString()) }
            var hidden by remember(dms.hidden) { mutableStateOf(dms.hidden) }
            SectionTitle("DEAD MAN'S SWITCH")
            SectionCard {
                Text(if (dms.enabled) "ARMED — deadline: ${TimeFmt.format(Instant.ofEpochSecond(dms.deadlineSec()))}" else "DISARMED", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = if (dms.enabled) AccentCoral else TextMute)
                Text("Last check-in: ${TimeFmt.format(Instant.ofEpochSecond(dms.lastCheckInSec))}", fontFamily = FontFamily.Monospace, color = TextMute, fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = hoursText, onValueChange = { hoursText = it }, modifier = Modifier.width(120.dp), singleLine = true, label = { Text("Hours") })
                    Checkbox(checked = hidden, onCheckedChange = { hidden = it })
                    Text("Stealth-hide count", color = TextMute, fontSize = 12.sp)
                    Button(onClick = { onArmDms(!dms.enabled, hoursText.toIntOrNull() ?: 72, hidden) }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text(if (dms.enabled) "Disarm" else "Arm Switch", fontFamily = FontFamily.Monospace) }
                    OutlinedButton(onClick = onCheckInDms) { Text("Check In Now", fontFamily = FontFamily.Monospace) }
                }
            }
            Spacer(Modifier.height(14.dp))
            NoteComposerSection(true, state.scheduledNotes.filter { it.isDms }, onComposeNote, onPublishNoteNow, onCancelNote, onDeleteNote)
        }
    }
}

@Composable
private fun NoteComposerSection(
    isDms: Boolean,
    notes: List<DesktopScheduledNoteRecord>,
    onCompose: (String, String, String, String, Boolean, List<String>, Boolean, Long, Boolean) -> Unit,
    onPublishNow: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var content by remember { mutableStateOf("") }
    var mediaUrls by remember { mutableStateOf("") }
    var cw by remember { mutableStateOf("") }
    var hashtags by remember { mutableStateOf("") }
    var delayMin by remember { mutableStateOf("60") }
    var pollOn by remember { mutableStateOf(false) }
    var pollOpt1 by remember { mutableStateOf("") }
    var pollOpt2 by remember { mutableStateOf("") }
    var pollOpt3 by remember { mutableStateOf("") }
    var pollMulti by remember { mutableStateOf(false) }

    SectionTitle(if (isDms) "COMPOSE DEAD MAN'S SWITCH NOTE" else "COMPOSE SCHEDULED NOTE")
    OutlinedTextField(value = content, onValueChange = { content = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Note content") })
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = mediaUrls, onValueChange = { mediaUrls = it }, modifier = Modifier.weight(2f), singleLine = true, label = { Text("Blossom media URL(s)") })
        OutlinedTextField(value = cw, onValueChange = { cw = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Content Warning") })
        OutlinedTextField(value = hashtags, onValueChange = { hashtags = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Hashtags") })
        if (!isDms) OutlinedTextField(value = delayMin, onValueChange = { delayMin = it }, modifier = Modifier.width(110.dp), singleLine = true, label = { Text("Delay (m)") })
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(checked = pollOn, onCheckedChange = { pollOn = it })
        Text("NIP-88 Poll", color = TextMute, fontSize = 12.sp)
        if (pollOn) { Checkbox(checked = pollMulti, onCheckedChange = { pollMulti = it }); Text("Multiple choice", color = TextMute, fontSize = 12.sp) }
    }
    if (pollOn) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = pollOpt1, onValueChange = { pollOpt1 = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Option 1") })
            OutlinedTextField(value = pollOpt2, onValueChange = { pollOpt2 = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Option 2") })
            OutlinedTextField(value = pollOpt3, onValueChange = { pollOpt3 = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Option 3 (opt)") })
        }
        Spacer(Modifier.height(6.dp))
    }
    Button(onClick = { onCompose(content, mediaUrls, cw, hashtags, pollOn, listOf(pollOpt1, pollOpt2, pollOpt3).filter { it.isNotBlank() }, pollMulti, delayMin.toLongOrNull() ?: 60L, isDms); content = ""; mediaUrls = ""; cw = ""; hashtags = ""; pollOpt1 = ""; pollOpt2 = ""; pollOpt3 = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) {
        Text(if (isDms) "Queue DMS Note" else "Schedule Note", fontFamily = FontFamily.Monospace)
    }

    Spacer(Modifier.height(14.dp))
    notes.forEach { n ->
        SectionCard {
            val whenStr = if (n.isDms) "Fires on DMS expiry" else "Scheduled: ${TimeFmt.format(Instant.ofEpochSecond(n.scheduledForSec))}"
            Text("[${n.status}] $whenStr" + if (n.pollEnabled) " · POLL" else "", fontFamily = FontFamily.Monospace, color = if (n.status == DesktopScheduledNoteRecord.STATUS_PUBLISHED) GreenOk else TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(n.content.take(240), color = TextPrimary, fontSize = 13.sp)
            n.publishedEventId?.let { Text("Event ID: $it", fontFamily = FontFamily.Monospace, color = GreenOk, fontSize = 11.sp) }
            n.lastError?.let { Text("Error: $it", fontFamily = FontFamily.Monospace, color = AccentCoral, fontSize = 11.sp) }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (n.status != DesktopScheduledNoteRecord.STATUS_PUBLISHED) Button(onClick = { onPublishNow(n.id) }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Publish Now", fontSize = 11.sp) }
                if (n.status == DesktopScheduledNoteRecord.STATUS_PENDING) OutlinedButton(onClick = { onCancel(n.id) }) { Text("Cancel", fontSize = 11.sp) }
                OutlinedButton(onClick = { onDelete(n.id) }) { Text("Delete", fontSize = 11.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SettingsTab(
    state: DesktopAppStateData,
    onGenerateAccount: (String) -> Unit,
    onImportNsec: (String, String) -> Unit,
    onSelectAccount: (String) -> Unit,
    onCopyNpub: (String) -> Unit,
    onCopyNsec: (String) -> Unit,
    onSelfSign: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onAddRelay: (String) -> Unit,
    onRemoveRelay: (String) -> Unit,
    onResetRelays: () -> Unit,
    onAddBlossom: (String) -> Unit,
    onSetDefaultBlossom: (String) -> Unit,
    onRemoveBlossom: (String) -> Unit,
    onPublishBlossomList: () -> Unit,
    onSaveTor: (Boolean, String, Int) -> Unit,
    onProbeTor: () -> Unit,
    onSetPin: (String) -> Unit,
    onClearPin: () -> Unit,
    onSaveDecoy: (String, String) -> Unit,
    onDeleteDecoy: (String) -> Unit,
    onDuressWipe: () -> Unit,
) {
    var acctLabel by remember { mutableStateOf("") }
    var importKey by remember { mutableStateOf("") }
    var relayInput by remember { mutableStateOf("") }
    var blossomInput by remember { mutableStateOf("") }
    var torReq by remember(state.security.torRequired) { mutableStateOf(state.security.torRequired) }
    var torHost by remember(state.security.customTorHost) { mutableStateOf(state.security.customTorHost) }
    var torPort by remember(state.security.customTorPort) { mutableStateOf(state.security.customTorPort.toString()) }
    var pinInput by remember { mutableStateOf("") }
    var decoyTitle by remember { mutableStateOf("") }
    var decoyBody by remember { mutableStateOf("") }

    SectionTitle("ACCOUNTS & ENCRYPTED KEY VAULT")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = acctLabel, onValueChange = { acctLabel = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Account label (optional)") })
        Button(onClick = { onGenerateAccount(acctLabel); acctLabel = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Generate Keypair", fontFamily = FontFamily.Monospace) }
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = importKey, onValueChange = { importKey = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Import nsec1… or 64-hex private key") })
        OutlinedButton(onClick = { onImportNsec(importKey, acctLabel); importKey = ""; acctLabel = "" }) { Text("Import Key", fontFamily = FontFamily.Monospace) }
    }
    Spacer(Modifier.height(8.dp))
    state.accounts.forEach { a ->
        val active = a.pubkeyHex == state.activePubkeyHex
        SectionCard {
            Text("${a.label} ${if (active) "[ACTIVE]" else ""}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = if (active) GreenOk else TextPrimary)
            Text(a.npub, fontFamily = FontFamily.Monospace, color = TextMute, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!active) OutlinedButton(onClick = { onSelectAccount(a.pubkeyHex) }) { Text("Use", fontSize = 11.sp) }
                OutlinedButton(onClick = { onCopyNpub(a.npub) }) { Text("Copy npub", fontSize = 11.sp) }
                OutlinedButton(onClick = { onCopyNsec(a.pubkeyHex) }) { Text("Copy nsec", fontSize = 11.sp) }
                OutlinedButton(onClick = { onSelfSign(a.pubkeyHex) }) { Text("Schnorr Check", fontSize = 11.sp) }
                OutlinedButton(onClick = { onRemoveAccount(a.pubkeyHex) }) { Text("Remove", fontSize = 11.sp, color = AccentCoral) }
            }
        }
        Spacer(Modifier.height(6.dp))
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("NOSTR RELAYS (${state.relays.size})")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = relayInput, onValueChange = { relayInput = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("wss://relay.damus.io") })
        Button(onClick = { onAddRelay(relayInput); relayInput = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Add") }
        OutlinedButton(onClick = onResetRelays) { Text("Reset Defaults") }
    }
    Spacer(Modifier.height(6.dp))
    state.relays.forEach { r ->
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(r, fontFamily = FontFamily.Monospace, color = TextPrimary, fontSize = 12.sp)
            OutlinedButton(onClick = { onRemoveRelay(r) }) { Text("Remove", fontSize = 11.sp) }
        }
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("BLOSSOM SERVERS (${state.blossomServers.size})")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = blossomInput, onValueChange = { blossomInput = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("https://blossom.primal.net") })
        Button(onClick = { onAddBlossom(blossomInput); blossomInput = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Add") }
        OutlinedButton(onClick = onPublishBlossomList) { Text("Publish BUD-03 (10063)", fontSize = 11.sp) }
    }
    Spacer(Modifier.height(6.dp))
    state.blossomServers.forEach { srv ->
        val isDef = srv == state.defaultBlossomServer
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(srv + if (isDef) " [DEFAULT]" else "", fontFamily = FontFamily.Monospace, color = if (isDef) GreenOk else TextPrimary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!isDef) OutlinedButton(onClick = { onSetDefaultBlossom(srv) }) { Text("Set Default", fontSize = 11.sp) }
                OutlinedButton(onClick = { onRemoveBlossom(srv) }) { Text("Remove", fontSize = 11.sp) }
            }
        }
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("TOR PROXY & KILL-SWITCH")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = torReq, onCheckedChange = { torReq = it })
        Text("Require Tor (fail-closed kill-switch)", color = TextPrimary, fontSize = 12.sp)
        OutlinedTextField(value = torHost, onValueChange = { torHost = it }, modifier = Modifier.width(130.dp), singleLine = true, label = { Text("Host") })
        OutlinedTextField(value = torPort, onValueChange = { torPort = it }, modifier = Modifier.width(90.dp), singleLine = true, label = { Text("Port") })
        Button(onClick = { onSaveTor(torReq, torHost, torPort.toIntOrNull() ?: 9050) }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Save Tor") }
        OutlinedButton(onClick = onProbeTor) { Text("Probe Local Tor") }
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("SECURITY: PIN LOCK, DECOY NOTES & DURESS WIPE")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = pinInput, onValueChange = { pinInput = it }, modifier = Modifier.width(180.dp), singleLine = true, placeholder = { Text("New PIN (4+ chars)") })
        Button(onClick = { onSetPin(pinInput); pinInput = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCoral)) { Text("Set PIN") }
        if (state.security.pinEnabled) OutlinedButton(onClick = onClearPin) { Text("Clear PIN") }
        Spacer(Modifier.width(16.dp))
        OutlinedButton(onClick = onDuressWipe) { Text("DURESS WIPE ALL", color = AccentCoral, fontFamily = FontFamily.Monospace) }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = decoyTitle, onValueChange = { decoyTitle = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Decoy note title") })
        OutlinedTextField(value = decoyBody, onValueChange = { decoyBody = it }, modifier = Modifier.weight(2f), singleLine = true, placeholder = { Text("Decoy note body") })
        OutlinedButton(onClick = { onSaveDecoy(decoyTitle, decoyBody); decoyTitle = ""; decoyBody = "" }) { Text("Add Decoy") }
    }
    state.security.decoyNotes.forEach { d ->
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${d.title}: ${d.body.take(80)}", color = TextMute, fontSize = 12.sp)
            OutlinedButton(onClick = { onDeleteDecoy(d.id) }) { Text("Delete", fontSize = 11.sp) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontFamily = FontFamily.Monospace, color = AccentCoral, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().background(CardDark, RoundedCornerShape(6.dp)).border(1.dp, BorderDark, RoundedCornerShape(6.dp)).padding(12.dp)) {
        content()
    }
}
