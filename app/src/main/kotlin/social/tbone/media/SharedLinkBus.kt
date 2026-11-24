package social.tbone.media

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Carries URLs shared into T-Post via the Android Share Sheet (`ACTION_SEND`).
 *
 * When a user shares a link from YouTube, X, TikTok, Instagram, Reddit, a web
 * browser, etc., [MainActivity] extracts the first HTTP(S) URL and deposits it
 * here. [BonyNavHost] observes [pendingUrl] to switch directly to the MEDIA
 * tab, and [MediaGalleryScreen] consumes it to open the "Download Linked Media"
 * sheet with the link pre-filled and metadata auto-fetched.
 */
@Singleton
class SharedLinkBus @Inject constructor() {

    private val _pendingUrl = MutableStateFlow<String?>(null)
    val pendingUrl: StateFlow<String?> = _pendingUrl.asStateFlow()

    fun submitFromIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_VIEW) return false

        val candidates = listOfNotNull(
            intent.getStringExtra(Intent.EXTRA_TEXT),
            intent.getStringExtra(Intent.EXTRA_SUBJECT),
            intent.dataString,
        )
        for (raw in candidates) {
            val url = LinkedMediaCommandBuilder.extractFirstUrl(raw)
            if (url != null) {
                _pendingUrl.value = url
                return true
            }
        }
        return false
    }

    fun submitUrl(rawText: String?): Boolean {
        val url = LinkedMediaCommandBuilder.extractFirstUrl(rawText) ?: return false
        _pendingUrl.value = url
        return true
    }

    fun consume(): String? {
        val current = _pendingUrl.value
        if (current != null) _pendingUrl.value = null
        return current
    }
}
