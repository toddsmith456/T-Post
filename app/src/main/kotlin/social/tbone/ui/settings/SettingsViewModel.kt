package social.tbone.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import social.tbone.account.Account
import social.tbone.account.AccountRepository
import social.tbone.settings.AppSettings
import social.tbone.settings.AvatarMode
import social.tbone.settings.ThemeMode
import social.tbone.settings.UiTheme
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val appSettings: AppSettings,
) : ViewModel() {

    val accounts: StateFlow<List<Account>> = accountRepository.accounts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeAccount: StateFlow<Account?> = accountRepository.activeAccount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val avatarMode: StateFlow<AvatarMode> = appSettings.avatarMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AvatarMode.REGULAR)

    val avatarAnimated: StateFlow<Boolean> = appSettings.avatarAnimated
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val themeMode: StateFlow<ThemeMode> = appSettings.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.DARK)

    /** Custom accent as "#RRGGBB", or null for the default green. */
    val accentColor: StateFlow<String?> = appSettings.accentColor

    val uiTheme: StateFlow<UiTheme> = appSettings.uiTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiTheme.BONY)

    fun setAvatarMode(mode: AvatarMode) {
        viewModelScope.launch { appSettings.setAvatarMode(mode) }
    }

    fun setAvatarAnimated(animated: Boolean) {
        viewModelScope.launch { appSettings.setAvatarAnimated(animated) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { appSettings.setThemeMode(mode) }
    }

    fun setAccentColor(hex: String?) {
        viewModelScope.launch { appSettings.setAccentColor(hex) }
    }

    fun setUiTheme(theme: UiTheme) {
        viewModelScope.launch { appSettings.setUiTheme(theme) }
    }

    fun switchAccount(pubkey: String) {
        viewModelScope.launch { accountRepository.setActiveAccount(pubkey) }
    }

    fun removeAccount(pubkey: String) {
        viewModelScope.launch { accountRepository.removeAccount(pubkey) }
    }

    // ── Stealth: hidden accounts ─────────────────────────────────────────────
    private val _hiddenUnlockMessage = MutableStateFlow<String?>(null)
    val hiddenUnlockMessage: StateFlow<String?> = _hiddenUnlockMessage.asStateFlow()

    fun hideAccount(pubkey: String, pin: String) {
        viewModelScope.launch {
            accountRepository.setHidden(pubkey, true, pin)
            _hiddenUnlockMessage.value = "Account hidden — only your PIN will bring it back"
            kotlinx.coroutines.delay(2500)
            _hiddenUnlockMessage.value = null
        }
    }

    fun unhideAccount(pubkey: String) {
        viewModelScope.launch {
            accountRepository.setHidden(pubkey, false)
        }
    }

    fun unlockHiddenAccount(pin: String) {
        viewModelScope.launch {
            val ok = accountRepository.unlockHiddenByPin(pin)
            _hiddenUnlockMessage.value = if (ok) "Hidden account unlocked" else "Wrong PIN"
            kotlinx.coroutines.delay(2000)
            _hiddenUnlockMessage.value = null
        }
    }

    fun clearHiddenMessage() { _hiddenUnlockMessage.value = null }
}
