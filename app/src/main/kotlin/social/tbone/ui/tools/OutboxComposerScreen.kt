package social.tbone.ui.tools

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import social.tbone.ui.theme.BonyColors
import social.tbone.ui.theme.BonyType
import social.tbone.ui.theme.appBorder

@Composable
fun OutboxComposerScreen(
    onBack: () -> Unit,
    viewModel: OutboxViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    var content by remember { mutableStateOf("") }
    var contentWarning by remember { mutableStateOf("") }
    var requireUnmetered by remember { mutableStateOf(false) }
    var expirationHours by remember { mutableStateOf<Int?>(null) }
    var notifyOnSent by remember { mutableStateOf(true) }
    val mediaUris = remember { mutableStateListOf<Pair<Uri, String>>() }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        for (uri in uris) {
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            mediaUris.add(uri to mime)
        }
    }

    val canQueue = content.isNotBlank() || mediaUris.isNotEmpty()
    val submitQueue = {
        viewModel.queuePost(
            content = content,
            contentWarning = contentWarning,
            mediaUris = mediaUris.toList(),
            requireUnmetered = requireUnmetered,
            expirationHours = expirationHours,
            notifyOnSent = notifyOnSent,
            onDone = onBack,
        )
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = BonyColors.Accent,
        unfocusedBorderColor = BonyColors.RuleStrong,
        focusedTextColor = BonyColors.Text,
        unfocusedTextColor = BonyColors.Text,
        cursorColor = BonyColors.Accent,
        focusedLabelColor = BonyColors.Accent,
        unfocusedLabelColor = BonyColors.TextMute,
        focusedContainerColor = BonyColors.Surface,
        unfocusedContainerColor = BonyColors.Surface,
    )
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = BonyColors.Bg,
        checkedTrackColor = BonyColors.Accent,
        uncheckedThumbColor = BonyColors.TextDim,
        uncheckedTrackColor = BonyColors.SurfaceAlt,
        uncheckedBorderColor = BonyColors.RuleStrong,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BonyColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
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
                text = "queue post",
                style = BonyType.body.copy(color = BonyColors.Text),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "queue",
                style = BonyType.caption.copy(
                    color = if (canQueue) BonyColors.Bg else BonyColors.TextMute,
                ),
                modifier = Modifier
                    .background(if (canQueue) BonyColors.Accent else BonyColors.SurfaceAlt)
                    .appBorder(1.dp, if (canQueue) BonyColors.Accent else BonyColors.Rule)
                    .clickable(enabled = canQueue, onClick = submitQueue)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(BonyColors.Rule))

        // ── Body ─────────────────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("Note content", style = BonyType.caption) },
                textStyle = BonyType.body.copy(color = BonyColors.Text),
                colors = fieldColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
            )

            OutlinedTextField(
                value = contentWarning,
                onValueChange = { contentWarning = it },
                label = { Text("Content warning (optional)", style = BonyType.caption) },
                textStyle = BonyType.body.copy(color = BonyColors.Text),
                colors = fieldColors,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .appBorder(1.dp, BonyColors.AccentDim)
                    .background(BonyColors.SurfaceAlt)
                    .clickable { picker.launch(arrayOf("image/*", "video/*", "audio/*")) }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.AttachFile,
                    contentDescription = null,
                    tint = BonyColors.Accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (mediaUris.isEmpty()) {
                        "attach media (uploaded to Blossom)"
                    } else {
                        "${mediaUris.size} file(s) attached"
                    },
                    style = BonyType.meta.copy(color = BonyColors.Text),
                    modifier = Modifier.weight(1f),
                )
                if (mediaUris.isNotEmpty()) {
                    Text(
                        text = "clear",
                        style = BonyType.caption.copy(color = BonyColors.Danger),
                        modifier = Modifier
                            .clickable { mediaUris.clear() }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .appBorder(1.dp, BonyColors.Rule)
                    .background(BonyColors.Surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("wi-fi / unmetered only", style = BonyType.meta.copy(color = BonyColors.Text))
                Switch(
                    checked = requireUnmetered,
                    onCheckedChange = { requireUnmetered = it },
                    colors = switchColors,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .appBorder(1.dp, BonyColors.Rule)
                    .background(BonyColors.Surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("notify when sent", style = BonyType.meta.copy(color = BonyColors.Text))
                Switch(
                    checked = notifyOnSent,
                    onCheckedChange = { notifyOnSent = it },
                    colors = switchColors,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("expiration", style = BonyType.caption.copy(color = BonyColors.TextMute))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutboxChoiceChip(
                        label = "never",
                        selected = expirationHours == null,
                        onClick = { expirationHours = null },
                    )
                    OutboxChoiceChip(
                        label = "24h",
                        selected = expirationHours == 24,
                        onClick = { expirationHours = 24 },
                    )
                    OutboxChoiceChip(
                        label = "7 days",
                        selected = expirationHours == 168,
                        onClick = { expirationHours = 168 },
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (canQueue) BonyColors.Accent else BonyColors.SurfaceAlt)
                    .appBorder(1.dp, if (canQueue) BonyColors.Accent else BonyColors.Rule)
                    .clickable(enabled = canQueue, onClick = submitQueue)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "QUEUE FOR SEND WHEN CONNECTED",
                    style = BonyType.button.copy(
                        color = if (canQueue) BonyColors.Bg else BonyColors.TextMute,
                    ),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun OutboxChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style = BonyType.caption.copy(
            color = if (selected) BonyColors.Bg else BonyColors.TextDim,
        ),
        modifier = Modifier
            .background(if (selected) BonyColors.Accent else BonyColors.SurfaceAlt)
            .appBorder(1.dp, if (selected) BonyColors.Accent else BonyColors.Rule)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}
