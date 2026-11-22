package social.tbone.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import social.tbone.db.ScheduledNoteEntity
import social.tbone.schedule.ScheduledNoteEventBuilder
import social.tbone.ui.theme.BonyColors
import social.tbone.ui.theme.BonyType
import social.tbone.ui.theme.appBorder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DMS_INTERVAL_PRESETS = listOf(
    12 to "12h",
    24 to "24h",
    72 to "3 days",
    168 to "7 days",
    336 to "14 days",
    720 to "30 days",
)

@Composable
fun DeadManSwitchScreen(
    onBack: () -> Unit,
    onSetupAppPin: () -> Unit,
    onSetupStealthPin: () -> Unit,
    onComposeNewNote: () -> Unit,
    onEditNote: (Long) -> Unit,
    viewModel: ScheduledNoteViewModel = hiltViewModel(),
) {
    val state by viewModel.dmsState.collectAsStateWithLifecycle()
    val work by viewModel.work.collectAsStateWithLifecycle()

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    var showCustomHoursDialog by remember { mutableStateOf(false) }
    var deleteConfirmId by remember { mutableStateOf<Long?>(null) }
    var publishConfirmId by remember { mutableStateOf<Long?>(null) }

    val dateTimeFmt = remember { SimpleDateFormat("EEE, MMM d · h:mm a", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BonyColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ── Top bar ──────────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Back",
                tint = BonyColors.Text,
                modifier = Modifier
                    .size(24.dp)
                    .clickable(onClick = onBack),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "dead man's switch",
                style = BonyType.body.copy(color = BonyColors.Text),
                modifier = Modifier.weight(1f),
            )
            if (state.pinEnabled) {
                Text(
                    text = if (state.dmsEnabled) "ARMED" else "DISARMED",
                    style = BonyType.caption.copy(
                        color = if (state.dmsEnabled) BonyColors.Danger else BonyColors.TextMute,
                    ),
                    modifier = Modifier
                        .appBorder(1.dp, if (state.dmsEnabled) BonyColors.Danger else BonyColors.Rule)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(BonyColors.Rule))

        work.error?.let { err ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BonyColors.Surface)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(err, style = BonyType.meta.copy(color = BonyColors.Danger), modifier = Modifier.weight(1f))
                Text("×", style = BonyType.body.copy(color = BonyColors.TextMute), modifier = Modifier.clickable { viewModel.clearBanner() })
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(BonyColors.Rule))
        }
        work.message?.let { msg ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BonyColors.Surface)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(msg, style = BonyType.meta.copy(color = BonyColors.Accent), modifier = Modifier.weight(1f))
                Text("×", style = BonyType.body.copy(color = BonyColors.TextMute), modifier = Modifier.clickable { viewModel.clearBanner() })
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(BonyColors.Rule))
        }

        // ── PIN Requirement Explainer Gate ───────────────────────────────────
        if (!state.pinEnabled) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appBorder(1.dp, BonyColors.AccentDim)
                        .background(BonyColors.Surface)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = BonyColors.Accent,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "app lock PIN required",
                            style = BonyType.body.copy(color = BonyColors.Text),
                        )
                    }

                    Text(
                        text = "How the Dead Man's Switch works:\n\n" +
                            "1. You write one or more scheduled notes (with optional Blossom media, polls, or links) and store them locally.\n" +
                            "2. You set an inactivity timer (for example, 3 days or 7 days).\n" +
                            "3. Every time you unlock T-Post with your App Lock PIN, the countdown resets automatically.\n" +
                            "4. If you fail to unlock the app before the countdown runs out, T-Post wakes up and publishes your armed notes to Nostr automatically.\n\n" +
                            "Why a PIN is required: unlocking the app is your proof-of-life check-in, and the App Lock keypad is also what lets you optionally hide this entire tool behind a separate stealth PIN.",
                        style = BonyType.meta.copy(color = BonyColors.TextDim),
                    )

                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "set up app lock PIN →",
                        style = BonyType.caption.copy(color = BonyColors.Bg),
                        modifier = Modifier
                            .background(BonyColors.Accent)
                            .clickable(onClick = onSetupAppPin)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            return@Column
        }

        // ── Main Dead Man's Switch Controls ──────────────────────────────────
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Arm / Disarm + Countdown Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .appBorder(1.dp, if (state.dmsEnabled) BonyColors.Danger else BonyColors.RuleStrong)
                    .background(BonyColors.Surface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.dmsEnabled) "switch armed" else "switch disarmed",
                            style = BonyType.body.copy(color = BonyColors.Text),
                        )
                        Text(
                            text = if (state.dmsEnabled && state.deadlineMillis > 0L) {
                                val rem = ScheduledNoteEventBuilder.formatCountdown(state.deadlineMillis - nowMillis)
                                "$rem remaining · fires ${dateTimeFmt.format(Date(state.deadlineMillis))}"
                            } else {
                                "Unlocking T-Post resets the countdown when armed."
                            },
                            style = BonyType.caption.copy(
                                color = if (state.dmsEnabled) BonyColors.Danger else BonyColors.TextMute,
                            ),
                        )
                    }
                    Switch(
                        checked = state.dmsEnabled,
                        onCheckedChange = { armed ->
                            viewModel.setDeadManArmed(armed, state.intervalHours)
                        },
                    )
                }

                if (state.dmsEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val lastLabel = if (state.lastCheckInMillis > 0L) {
                            "last check-in: ${dateTimeFmt.format(Date(state.lastCheckInMillis))}"
                        } else ""
                        Text(lastLabel, style = BonyType.caption.copy(color = BonyColors.TextMute))
                        Text(
                            text = "check in now",
                            style = BonyType.caption.copy(color = BonyColors.Accent),
                            modifier = Modifier
                                .appBorder(1.dp, BonyColors.Accent)
                                .clickable { viewModel.checkInNow() }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            // 2. Inactivity Timeout Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .appBorder(1.dp, BonyColors.Rule)
                    .background(BonyColors.Surface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "inactivity timeout",
                        style = BonyType.body.copy(color = BonyColors.Text),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = ScheduledNoteEventBuilder.formatIntervalHours(state.intervalHours),
                        style = BonyType.caption.copy(color = BonyColors.Accent),
                    )
                }
                Text(
                    text = "How long without unlocking T-Post before armed notes are published automatically.",
                    style = BonyType.caption.copy(color = BonyColors.TextMute),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DMS_INTERVAL_PRESETS.forEach { (hours, label) ->
                        val selected = state.intervalHours == hours
                        Text(
                            text = label,
                            style = BonyType.caption.copy(
                                color = if (selected) BonyColors.Bg else BonyColors.TextDim,
                            ),
                            modifier = Modifier
                                .background(if (selected) BonyColors.Accent else BonyColors.SurfaceAlt)
                                .appBorder(1.dp, if (selected) BonyColors.Accent else BonyColors.Rule)
                                .clickable { viewModel.setDeadManInterval(hours) }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                    Text(
                        text = "custom…",
                        style = BonyType.caption.copy(color = BonyColors.Accent),
                        modifier = Modifier
                            .appBorder(1.dp, BonyColors.AccentDim)
                            .background(BonyColors.SurfaceAlt)
                            .clickable { showCustomHoursDialog = true }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }

            // 3. Stealth Mode & Secondary PIN Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .appBorder(1.dp, if (state.hiddenFromTools) BonyColors.Accent else BonyColors.Rule)
                    .background(BonyColors.Surface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.VisibilityOff,
                        contentDescription = null,
                        tint = BonyColors.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "stealth access (hide tool)",
                        style = BonyType.body.copy(color = BonyColors.Text),
                    )
                }
                Text(
                    text = "Set a separate 4-digit stealth PIN so you can completely hide Dead Man's Switch from the Tools tab. Entering that stealth PIN on the App Lock keypad unlocks T-Post straight into this screen.",
                    style = BonyType.caption.copy(color = BonyColors.TextMute),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (state.stealthPinEnabled) "change stealth PIN" else "set stealth PIN",
                        style = BonyType.caption.copy(color = BonyColors.Accent),
                        modifier = Modifier
                            .appBorder(1.dp, BonyColors.Accent)
                            .background(BonyColors.SurfaceAlt)
                            .clickable(onClick = onSetupStealthPin)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    if (state.stealthPinEnabled) {
                        Text(
                            text = "remove PIN",
                            style = BonyType.caption.copy(color = BonyColors.Danger),
                            modifier = Modifier
                                .appBorder(1.dp, BonyColors.Rule)
                                .clickable { viewModel.removeStealthPin() }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "hide from Tools tab",
                            style = BonyType.meta.copy(
                                color = if (state.stealthPinEnabled) BonyColors.Text else BonyColors.TextMute,
                            ),
                        )
                        Text(
                            text = if (state.stealthPinEnabled) {
                                if (state.hiddenFromTools) "Hidden — open via stealth PIN on App Lock" else "Currently visible in Tools"
                            } else {
                                "Set a stealth PIN above first"
                            },
                            style = BonyType.caption.copy(color = BonyColors.TextMute),
                        )
                    }
                    Switch(
                        checked = state.hiddenFromTools,
                        enabled = state.stealthPinEnabled,
                        onCheckedChange = { hide -> viewModel.setHiddenFromTools(hide) },
                    )
                }
            }

            // 4. Armed Notes Queue
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val pendingCount = state.notes.count { it.status == ScheduledNoteEntity.STATUS_PENDING }
                Text(
                    text = "armed notes ($pendingCount pending)",
                    style = BonyType.body.copy(color = BonyColors.Text),
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .appBorder(1.dp, BonyColors.Accent)
                        .background(BonyColors.SurfaceAlt)
                        .clickable(onClick = onComposeNewNote)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, tint = BonyColors.Accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("add note", style = BonyType.caption.copy(color = BonyColors.Accent))
                }
            }

            if (state.notes.isEmpty()) {
                Text(
                    text = "No notes armed yet. Tap “add note” to compose a note with text, media, links, or polls that will publish if the switch triggers.",
                    style = BonyType.meta.copy(color = BonyColors.TextMute),
                    modifier = Modifier
                        .fillMaxWidth()
                        .appBorder(1.dp, BonyColors.Rule)
                        .background(BonyColors.Surface)
                        .padding(14.dp),
                )
            } else {
                state.notes.forEach { note ->
                    val isPublishing = note.id in work.publishingIds
                    ScheduledNoteCard(
                        note = note,
                        scheduleLabel = if (note.status == ScheduledNoteEntity.STATUS_PUBLISHED && note.publishedAtMillis != null) {
                            "published ${dateTimeFmt.format(Date(note.publishedAtMillis))}"
                        } else if (state.dmsEnabled) {
                            "armed · fires on expiry"
                        } else {
                            "queued (switch disarmed)"
                        },
                        countdownLabel = null,
                        isPublishing = isPublishing,
                        onEdit = { onEditNote(note.id) },
                        onPublishNow = { publishConfirmId = note.id },
                        onDelete = { deleteConfirmId = note.id },
                    )
                }
            }
        }
    }

    if (showCustomHoursDialog) {
        var hoursText by remember { mutableStateOf(state.intervalHours.toString()) }
        AlertDialog(
            onDismissRequest = { showCustomHoursDialog = false },
            title = { Text("custom timeout (hours)", style = BonyType.body.copy(color = BonyColors.Text)) },
            text = {
                OutlinedTextField(
                    value = hoursText,
                    onValueChange = { hoursText = it.filter { c -> c.isDigit() } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Hours (1 – 8760)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val h = hoursText.toIntOrNull()?.coerceIn(1, 24 * 365)
                        if (h != null) viewModel.setDeadManInterval(h)
                        showCustomHoursDialog = false
                    },
                ) {
                    Text("save", color = BonyColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomHoursDialog = false }) {
                    Text("cancel", color = BonyColors.TextMute)
                }
            },
        )
    }

    publishConfirmId?.let { id ->
        AlertDialog(
            onDismissRequest = { publishConfirmId = null },
            title = { Text("publish armed note now?", style = BonyType.body.copy(color = BonyColors.Text)) },
            text = { Text("This immediately signs and broadcasts this Dead Man's Switch note to your Nostr relays.", style = BonyType.meta.copy(color = BonyColors.TextDim)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.publishNow(id)
                        publishConfirmId = null
                    },
                ) {
                    Text("publish now", color = BonyColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { publishConfirmId = null }) {
                    Text("cancel", color = BonyColors.TextMute)
                }
            },
        )
    }

    deleteConfirmId?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteConfirmId = null },
            title = { Text("delete armed note?", style = BonyType.body.copy(color = BonyColors.Text)) },
            text = { Text("Removes this note from the Dead Man's Switch queue.", style = BonyType.meta.copy(color = BonyColors.TextDim)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteNote(id)
                        deleteConfirmId = null
                    },
                ) {
                    Text("delete", color = BonyColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmId = null }) {
                    Text("cancel", color = BonyColors.TextMute)
                }
            },
        )
    }
}
