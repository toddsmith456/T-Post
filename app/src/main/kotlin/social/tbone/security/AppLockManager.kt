package social.tbone.security

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import social.tbone.settings.AppSettings
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

@Singleton
class AppLockManager @Inject constructor(
    private val appSettings: AppSettings,
    private val scope: CoroutineScope,
    @ApplicationContext context: Context,
) {
    private val timeout = BackgroundPinTimeout(context, scope, "app")
    val isLocked: StateFlow<Boolean> = timeout.locked
    val isPinEnabled: StateFlow<Boolean> = appSettings.pinEnabled
    val isDuressPinEnabled: StateFlow<Boolean> = appSettings.duressPinEnabled
    val isDmsPinEnabled: StateFlow<Boolean> = appSettings.dmsPinEnabled
    val isDmsHidden: StateFlow<Boolean> = appSettings.dmsHidden

    /**
     * One-shot navigation trigger set when the user enters the stealth Dead
     * Man's Switch PIN on the App Lock keypad. Consumed by `BonyNavHost` to
     * jump straight to the Dead Man's Switch screen even when hidden from Tools.
     */
    private val _pendingOpenDms = MutableStateFlow(false)
    val pendingOpenDms: StateFlow<Boolean> = _pendingOpenDms.asStateFlow()

    private val unlockListeners = CopyOnWriteArrayList<() -> Unit>()

    fun registerUnlockListener(listener: () -> Unit) {
        unlockListeners.addIfAbsent(listener)
    }

    fun consumePendingOpenDms() {
        _pendingOpenDms.value = false
    }

    init {
        scope.launch {
            appSettings.initialized.first { it }
            timeout.initialize(appSettings.pinEnabled.value, appSettings.pinAutoLockMinutes.value)
            combine(appSettings.pinEnabled, appSettings.pinAutoLockMinutes) { enabled, minutes -> enabled to minutes }
                .collect { (enabled, minutes) -> timeout.settingsChanged(enabled, minutes) }
        }
    }

    /** Secret decoy exit must never inherit an unlocked foreground session. */
    suspend fun lockForStealthExit() {
        appSettings.initialized.first { it }
        timeout.initialize(appSettings.pinEnabled.value, appSettings.pinAutoLockMinutes.value)
        timeout.lock()
    }

    fun lock() = timeout.lock()

    fun unlock() {
        timeout.unlock()
        notifyUnlocked()
    }

    /** Unlocks the app via the secondary stealth Dead Man's Switch PIN. */
    fun unlockToDeadManSwitch() {
        _pendingOpenDms.value = true
        timeout.unlock()
        notifyUnlocked()
    }

    private fun notifyUnlocked() {
        unlockListeners.forEach { listener -> runCatching { listener() } }
    }

    fun onAppBackgrounded() = timeout.onBackground()
    fun onAppForegrounded() = timeout.onForeground()

    suspend fun verifyPin(input: String): Boolean {
        val stored = appSettings.getPinHash() ?: return false
        val ok = PinHasher.verify(input, stored)
        // Auto-upgrade legacy hash on successful verify (no extra user step)
        if (ok && PinHasher.isLegacy(stored)) {
            appSettings.setPinHash(PinHasher.hash(input))
        }
        return ok
    }

    suspend fun isDuressPin(input: String): Boolean {
        if (!appSettings.getDuressPinEnabled()) return false
        val stored = appSettings.getDuressPinHash() ?: return false
        val ok = PinHasher.verify(input, stored)
        if (ok && PinHasher.isLegacy(stored)) {
            appSettings.setDuressPinHash(PinHasher.hash(input))
        }
        return ok
    }

    /**
     * True when the entered PIN matches the secondary Dead Man's Switch
     * stealth PIN (unlocks the app and opens Dead Man's Switch directly).
     */
    suspend fun isDmsPin(input: String): Boolean {
        if (!appSettings.getDmsPinEnabled()) return false
        val stored = appSettings.getDmsPinHash() ?: return false
        if (stored.isBlank()) return false
        val ok = PinHasher.verify(input, stored)
        if (ok && PinHasher.isLegacy(stored)) {
            appSettings.setDmsPinHash(PinHasher.hash(input))
        }
        return ok
    }

    suspend fun setPin(pin: String) {
        // If the new unlock PIN happens to collide with the DMS stealth PIN, clear the DMS PIN & unhide.
        val dmsHash = appSettings.getDmsPinHash()
        if (!dmsHash.isNullOrBlank() && PinHasher.verify(pin, dmsHash)) {
            disableDmsPin()
        }
        appSettings.setPinHash(PinHasher.hash(pin))
        appSettings.setPinEnabled(true)
        timeout.unlock()
        notifyUnlocked()
    }

    suspend fun setDuressPin(pin: String): Boolean {
        val unlockHash = appSettings.getPinHash()
        // Compare via hashes — prevent duress == unlock
        if (unlockHash != null && PinHasher.verify(pin, unlockHash)) return false
        val dmsHash = appSettings.getDmsPinHash()
        if (!dmsHash.isNullOrBlank() && PinHasher.verify(pin, dmsHash)) return false
        appSettings.setDuressPinHash(PinHasher.hash(pin))
        appSettings.setDuressPinEnabled(true)
        return true
    }

    /**
     * Sets the secondary stealth PIN used on the App Lock keypad to open the
     * (optionally hidden) Dead Man's Switch screen. Must differ from both the
     * unlock PIN and any configured duress PIN.
     */
    suspend fun setDmsPin(pin: String): Boolean {
        val unlockHash = appSettings.getPinHash()
        if (unlockHash != null && PinHasher.verify(pin, unlockHash)) return false
        if (appSettings.getDuressPinEnabled()) {
            val duressHash = appSettings.getDuressPinHash()
            if (!duressHash.isNullOrBlank() && PinHasher.verify(pin, duressHash)) return false
        }
        appSettings.setDmsPinHash(PinHasher.hash(pin))
        appSettings.setDmsPinEnabled(true)
        return true
    }

    suspend fun disableDmsPin() {
        appSettings.setDmsPinEnabled(false)
        appSettings.setDmsPinHash("")
        // Never leave the Dead Man's Switch hidden with no way to open it.
        appSettings.setDmsHidden(false)
    }

    suspend fun disableDuressPin() {
        appSettings.setDuressPinEnabled(false)
        appSettings.setDuressPinHash("")
    }

    suspend fun disablePin() {
        appSettings.setPinEnabled(false)
        // Disarm & unhide Dead Man's Switch when App Lock is turned off so no
        // hidden tool or un-resettable countdown is left behind.
        appSettings.setDmsEnabled(false)
        appSettings.setDmsHidden(false)
        appSettings.setDmsCheckIn(0L, 0L)
        timeout.settingsChanged(false, appSettings.pinAutoLockMinutes.value)
    }


}
