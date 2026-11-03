package social.tbone

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import social.tbone.account.signer.AmberSignerBridge
import social.tbone.nostr.relay.RelayAuthManager
import social.tbone.settings.AppSettings
import social.tbone.ui.BonyNavHost
import social.tbone.ui.SigningOverlay
import social.tbone.ui.theme.ThemeHost
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var amberBridge: AmberSignerBridge
    @Inject lateinit var relayAuthManager: RelayAuthManager
    @Inject lateinit var appSettings: AppSettings

    private val amberLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        amberBridge.onResult(result.resultCode, result.data)
    }

    /** Gate external links in one place, including ACTION_VIEW wrapped in a chooser. */
    override fun startActivity(intent: Intent) = startActivity(intent, null)

    override fun startActivity(intent: Intent, options: Bundle?) {
        @Suppress("DEPRECATION")
        val target = if (intent.action == Intent.ACTION_CHOOSER) {
            intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        } else intent
        val uri = target?.takeIf { it.action == Intent.ACTION_VIEW }?.data
        val scheme = uri?.scheme?.lowercase()
        // File/content intents are local operations; the signer is a protocol
        // handoff rather than a link and must not interrupt signing.
        val external = uri != null && scheme != null && scheme !in setOf("file", "content", "nostrsigner")
        if (external && ::appSettings.isInitialized && !appSettings.initialized.value) {
            lifecycleScope.launch {
                appSettings.initialized.first { it }
                if (!isFinishing && !isDestroyed) startActivity(intent, options)
            }
            return
        }
        if (external && ::appSettings.isInitialized && appSettings.confirmExternalLinks.value) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                android.app.AlertDialog.Builder(this)
                    .setTitle("Open external link?")
                    .setMessage(uri.toString())
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Open") { _, _ ->
                        runCatching { launchExternalIntent(intent, options) }
                            .onFailure { android.widget.Toast.makeText(this, "Could not open link", android.widget.Toast.LENGTH_SHORT).show() }
                    }
                    .show()
            }
        } else {
            launchExternalIntent(intent, options)
        }
    }

    private fun launchExternalIntent(intent: Intent, options: Bundle?) {
        super.startActivity(intent, options)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Opaque window background so not even the very first frame (or a
        // returning process) can flash a previous screen behind the UI.
        window.decorView.setBackgroundColor(android.graphics.Color.parseColor("#0A0A0A"))

        // Forward pending Amber sign requests to the system intent launcher
        lifecycleScope.launch {
            amberBridge.pendingRequest.collect { request ->
                request?.let { amberLauncher.launch(it.intent) }
            }
        }

        relayAuthManager.start(lifecycleScope)

        setContent {
            ThemeHost {
                Box(modifier = Modifier.fillMaxSize()) {
                    BonyNavHost()
                    // Non-blocking "signing…" indicator while an external or
                    // remote signer is handling a request.
                    SigningOverlay()
                }
            }
        }
    }
}
