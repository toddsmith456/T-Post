package social.tbone.ui.tools

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@OptIn(ExperimentalMaterial3Api::class)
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Queue Post") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("Note content") },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
            )

            OutlinedTextField(
                value = contentWarning,
                onValueChange = { contentWarning = it },
                label = { Text("Content warning (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedButton(
                onClick = { picker.launch(arrayOf("image/*", "video/*", "audio/*")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.AttachFile, contentDescription = null)
                Spacer(Modifier.padding(4.dp))
                Text(
                    if (mediaUris.isEmpty()) "Attach media (uploaded to Blossom)"
                    else "${mediaUris.size} file(s) attached",
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Wi-Fi / Unmetered only", style = MaterialTheme.typography.bodyLarge)
                Switch(checked = requireUnmetered, onCheckedChange = { requireUnmetered = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Notify when sent", style = MaterialTheme.typography.bodyLarge)
                Switch(checked = notifyOnSent, onCheckedChange = { notifyOnSent = it })
            }

            Text("Expiration", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = expirationHours == null,
                    onClick = { expirationHours = null },
                    label = { Text("Never") },
                )
                FilterChip(
                    selected = expirationHours == 24,
                    onClick = { expirationHours = 24 },
                    label = { Text("24h") },
                )
                FilterChip(
                    selected = expirationHours == 168,
                    onClick = { expirationHours = 168 },
                    label = { Text("7 days") },
                )
            }

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = {
                    viewModel.queuePost(
                        content = content,
                        contentWarning = contentWarning,
                        mediaUris = mediaUris.toList(),
                        requireUnmetered = requireUnmetered,
                        expirationHours = expirationHours,
                        notifyOnSent = notifyOnSent,
                        onDone = onBack,
                    )
                },
                enabled = content.isNotBlank() || mediaUris.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Queue for Send When Connected")
            }
        }
    }
}
