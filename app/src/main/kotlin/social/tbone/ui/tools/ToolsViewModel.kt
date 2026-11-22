package social.tbone.ui.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import social.tbone.bridge.FacebookBridgeManager
import social.tbone.db.ScheduledNoteEntity
import social.tbone.schedule.ScheduledNoteManager
import social.tbone.settings.AppSettings
import javax.inject.Inject

data class ToolsSummary(
    val totalBridges: Int = 0,
    val activeBridges: Int = 0,
    val totalSyncedPosts: Int = 0,
    val pendingScheduledNotes: Int = 0,
    val dmsEnabled: Boolean = false,
    val dmsHidden: Boolean = false,
    val dmsPendingNotes: Int = 0,
)

@HiltViewModel
class ToolsViewModel @Inject constructor(
    bridgeManager: FacebookBridgeManager,
    scheduledNoteManager: ScheduledNoteManager,
    appSettings: AppSettings,
) : ViewModel() {

    val summary: StateFlow<ToolsSummary> = combine(
        bridgeManager.observeBridges(),
        scheduledNoteManager.observeScheduledNotes(),
        scheduledNoteManager.observeDeadManSwitchNotes(),
        appSettings.dmsEnabled,
        appSettings.dmsHidden,
    ) { bridges, scheduled, dmsNotes, dmsEnabled, dmsHidden ->
        ToolsSummary(
            totalBridges = bridges.size,
            activeBridges = bridges.count { it.enabled },
            totalSyncedPosts = bridges.sumOf { it.syncedPostCount },
            pendingScheduledNotes = scheduled.count { it.status == ScheduledNoteEntity.STATUS_PENDING },
            dmsEnabled = dmsEnabled,
            dmsHidden = dmsHidden,
            dmsPendingNotes = dmsNotes.count { it.status == ScheduledNoteEntity.STATUS_PENDING },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ToolsSummary())
}
