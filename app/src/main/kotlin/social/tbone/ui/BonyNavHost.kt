package social.tbone.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import social.tbone.account.AccountRepository
import social.tbone.ui.components.BonyBottomBar
import social.tbone.ui.components.BottomTab
import social.tbone.ui.components.LocalUiDeclutter
import social.tbone.ui.onboarding.OnboardingScreen
import social.tbone.ui.profile.ProfileEditScreen
import social.tbone.ui.settings.AccountManagementScreen
import social.tbone.ui.settings.SettingsScreen
import social.tbone.ui.theme.BonyColors
import social.tbone.ui.theme.ThemeViewModel
import social.tbone.ui.toolbox.webxdc.XdcPlayerScreen
import social.tbone.ui.toolbox.webxdc.XdcScreen
import javax.inject.Inject

private const val ROUTE_ONBOARDING        = "onboarding"
private const val ROUTE_WEBXDC            = "webxdc"
private const val ROUTE_SETTINGS          = "settings"
private const val ROUTE_XDC_PLAYER        = "webxdc_player/{appId}"
private const val ROUTE_PROFILE_EDIT      = "profile_edit"
private const val ROUTE_ADD_ACCOUNT       = "add_account"
private const val ROUTE_ACCOUNT_MANAGEMENT = "account_management"

@Composable
fun BonyNavHost() {
    val viewModel: StartupViewModel = hiltViewModel()
    val chromeSettings: ThemeViewModel = hiltViewModel()
    val uiDeclutter by chromeSettings.uiDeclutterEnabled.collectAsStateWithLifecycle()
    val startupState by viewModel.startupState.collectAsStateWithLifecycle()
    val navController = rememberNavController()

    LaunchedEffect(startupState) {
        if (startupState is StartupState.Ready && !(startupState as StartupState.Ready).hasAccount) {
            navController.navigate(ROUTE_ONBOARDING) { popUpTo(0) { inclusive = true } }
        }
    }

    when (startupState) {
        StartupState.Loading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = BonyColors.Accent, strokeWidth = 1.dp)
            }
        }
        is StartupState.Ready -> {
            val start = if ((startupState as StartupState.Ready).hasAccount) ROUTE_WEBXDC else ROUTE_ONBOARDING

            CompositionLocalProvider(
                LocalUiDeclutter provides uiDeclutter,
            ) {
                NavHost(navController = navController, startDestination = start) {
                    composable(ROUTE_ONBOARDING) {
                        OnboardingScreen(
                            onAccountAdded = {
                                navController.navigate(ROUTE_WEBXDC) {
                                    popUpTo(ROUTE_ONBOARDING) { inclusive = true }
                                }
                            }
                        )
                    }
                    composable(ROUTE_WEBXDC) {
                        // The webxdc tool is the app's main function: it owns
                        // the WEBXDC tab with the shared bottom bar below it.
                        WithBottomBar(current = BottomTab.WEBXDC, navController = navController) {
                            XdcScreen(
                                onBack = { /* root tab — nothing to pop */ },
                                onOpenApp = { appId ->
                                    navController.navigate("webxdc_player/" + Uri.encode(appId))
                                },
                            )
                        }
                    }
                    composable(ROUTE_SETTINGS) {
                        WithBottomBar(current = BottomTab.SETTINGS, navController = navController) {
                            SettingsScreen(
                                onBack = { /* root tab — nothing to pop */ },
                                onAddAccount = { navController.navigate(ROUTE_ADD_ACCOUNT) },
                                onAccountManagement = { navController.navigate(ROUTE_ACCOUNT_MANAGEMENT) },
                                onProfileEdit = { navController.navigate(ROUTE_PROFILE_EDIT) },
                            )
                        }
                    }
                    composable(
                        ROUTE_XDC_PLAYER,
                        arguments = listOf(navArgument("appId") { type = NavType.StringType }),
                    ) {
                        // Full screen on purpose: a mini app needs every pixel and
                        // must not sit under the app's bottom navigation.
                        XdcPlayerScreen(onBack = { navController.popBackStack() })
                    }
                    composable(ROUTE_PROFILE_EDIT) {
                        ProfileEditScreen(onBack = { navController.popBackStack() })
                    }
                    composable(ROUTE_ACCOUNT_MANAGEMENT) {
                        AccountManagementScreen(
                            onBack = { navController.popBackStack() },
                            onAddAccount = { navController.navigate(ROUTE_ADD_ACCOUNT) },
                        )
                    }
                    composable(ROUTE_ADD_ACCOUNT) {
                        OnboardingScreen(
                            onAccountAdded = {
                                navController.navigate(ROUTE_WEBXDC) {
                                    popUpTo(navController.graph.findStartDestination().id) { inclusive = false }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

// ── Bottom-bar tab navigation ────────────────────────────────────────────────

/** Route for each bottom-bar tab. */
private fun routeFor(tab: BottomTab): String = when (tab) {
    BottomTab.WEBXDC -> ROUTE_WEBXDC
    BottomTab.SETTINGS -> ROUTE_SETTINGS
}

/**
 * Switches tabs the way a bottom bar should: one entry per tab (no stacking),
 * with each tab's own scroll position preserved.
 */
private fun NavHostController.switchToTab(tab: BottomTab) {
    navigate(routeFor(tab)) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * Wraps a top-level screen in the shared bottom bar so both tabs keep it.
 */
@Composable
private fun WithBottomBar(
    current: BottomTab,
    navController: NavHostController,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BonyColors.Bg),
    ) {
        Box(modifier = Modifier.weight(1f)) { content() }
        BonyBottomBar(
            selected = current,
            onSelect = { tab -> navController.switchToTab(tab) },
        )
    }
}

// ── Startup ViewModel ─────────────────────────────────────────────────────────

sealed interface StartupState {
    data object Loading : StartupState
    data class Ready(val hasAccount: Boolean) : StartupState
}

@HiltViewModel
class StartupViewModel @Inject constructor(
    accountRepository: AccountRepository,
) : ViewModel() {
    val startupState: StateFlow<StartupState> = accountRepository.activeAccount
        .map { account -> StartupState.Ready(hasAccount = account != null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StartupState.Loading)
}
