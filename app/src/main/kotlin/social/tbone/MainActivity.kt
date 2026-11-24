package social.tbone

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import social.tbone.account.signer.AmberSignerBridge
import social.tbone.nostr.relay.RelayAuthManager
import social.tbone.security.AppLockManager
import social.tbone.security.ScreenTimeManager
import social.tbone.settings.AppSettings
import social.tbone.settings.ContentFilterProvider
import social.tbone.stealth.StealthManager
import social.tbone.ui.BonyNavHost
import social.tbone.ui.SigningOverlay
import social.tbone.ui.lock.ScreenTimeLockScreen
import social.tbone.ui.media.ScreenBrightness
import social.tbone.ui.theme.ThemeHost
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var amberBridge: AmberSignerBridge
    @Inject lateinit var relayAuthManager: RelayAuthManager
    @Inject lateinit var lockManager: AppLockManager
    @Inject lateinit var screenTimeManager: ScreenTimeManager
    @Inject lateinit var stealthManager: StealthManager
    @Inject lateinit var appSettings: AppSettings
    @Inject lateinit var sharedLinkBus: social.tbone.media.SharedLinkBus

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
        sharedLinkBus.submitFromIntent(intent)

        // Stealth: re-apply the launcher alias (Notepad disguise vs T-Post) on
        // every cold start so a failed switch never leaves no launcher behind.
        lifecycleScope.launch {
            appSettings.initialized.first { it }
            runCatching { stealthManager.setNotepadFront(appSettings.notepadFrontEnabled.value) }
                .onFailure { timber.log.Timber.e(it, "Could not synchronize launcher disguise") }
        }

        // Opaque window background so not even the very first frame (or a
        // returning process) can flash a previous screen behind the lock.
        window.decorView.setBackgroundColor(android.graphics.Color.parseColor("#0A0A0A"))

        // Forward pending Amber sign requests to the system intent launcher
        lifecycleScope.launch {
            amberBridge.pendingRequest.collect { request ->
                request?.let { amberLauncher.launch(it.intent) }
            }
        }

        relayAuthManager.start(lifecycleScope)

        // Screenshot blocker: FLAG_SECURE whenever the app-wide toggle is on.
        // Managed here (the window owner) so it can never be cleared
        // mid-navigation between screens.
        lifecycleScope.launch {
            appSettings.screenshotBlockEnabled.collect { block ->
                if (block) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE,
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }

        setContent {
            ThemeHost {
                val brightness by ScreenBrightness.level.collectAsStateWithLifecycle()
                val screenTimeLocked by screenTimeManager.locked.collectAsStateWithLifecycle()
                Box(modifier = Modifier.fillMaxSize()) {
                    // Content filters (blocked authors, NSFW, hidden + bleeped
                    // words) are provided app-wide so the composer preview and
                    // every rendered note honour them.
                    ContentFilterProvider {
                        BonyNavHost()
                    }
                    // Parental screen-time lock: drawn OVER everything (but under
                    // the brightness dim) once the daily allowance is used up.
                    if (screenTimeLocked) {
                        ScreenTimeLockScreen(
                            onUnlocked = {},
                            verifyPin = { pin -> screenTimeManager.unlockWithParentalPin(pin) },
                        )
                    }
                    // Non-blocking "signing…" indicator while an external or
                    // remote signer is handling a request.
                    SigningOverlay()
                    // App-wide brightness overlay (dim = black, brighten = white).
                    // Non-interactive — touches pass straight through.
                    if (brightness != ScreenBrightness.NORMAL) {
                        val overlayColor = if (brightness < ScreenBrightness.NORMAL) {
                            androidx.compose.ui.graphics.Color.Black.copy(
                                alpha = ((ScreenBrightness.NORMAL - brightness) * 1.6f)
                                    .coerceIn(0f, 0.75f)
                            )
                        } else {
                            androidx.compose.ui.graphics.Color.White.copy(
                                alpha = ((brightness - ScreenBrightness.NORMAL) * 0.8f)
                                    .coerceIn(0f, 0.35f)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(overlayColor),
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedLinkBus.submitFromIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        screenTimeManager.onAppForeground()
    }

    override fun onPause() {
        super.onPause()
        screenTimeManager.onAppBackground()
    }

    override fun onStart() {
        super.onStart()
        lockManager.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        lockManager.onAppBackgrounded()
    }
}
