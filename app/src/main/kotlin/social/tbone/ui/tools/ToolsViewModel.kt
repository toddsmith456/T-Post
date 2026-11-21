package social.tbone.ui.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import social.tbone.bridge.FacebookBridgeManager
import javax.inject.Inject

data class ToolsSummary(
    val totalBridges: Int = 0,
    val activeBridges: Int = 0,
    val totalSyncedPosts: Int = 0,
)

@HiltViewModel
class ToolsViewModel @Inject constructor(
    bridgeManager: FacebookBridgeManager,
) : ViewModel() {

    val summary: StateFlow<ToolsSummary> = bridgeManager.observeBridges()
        .map { bridges ->
            ToolsSummary(
                totalBridges = bridges.size,
                activeBridges = bridges.count { it.enabled },
                totalSyncedPosts = bridges.sumOf { it.syncedPostCount },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ToolsSummary())
}
