package social.tbone.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import social.tbone.bridge.BridgeCreationStep
import social.tbone.bridge.BridgeInitialBackfill
import social.tbone.bridge.FacebookBridgeManager
import social.tbone.db.FacebookBridgeEntity
import social.tbone.db.FacebookBridgedPostEntity
import social.tbone.nostr.Nip19
import javax.inject.Inject

data class FacebookBridgeUiState(
    val bridges: List<FacebookBridgeEntity> = emptyList(),
    val creating: Boolean = false,
    val creationStep: BridgeCreationStep? = null,
    val syncingBridgeIds: Set<Long> = emptySet(),
    val refreshingBridgeIds: Set<Long> = emptySet(),
    val canScheduleExactAlarms: Boolean = true,
    val message: String? = null,
    val error: String? = null,
)

@HiltViewModel
class FacebookBridgeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val manager: FacebookBridgeManager,
) : ViewModel() {

    private val localState = MutableStateFlow(
        FacebookBridgeUiState(canScheduleExactAlarms = manager.canScheduleExactAlarms()),
    )

    val uiState: StateFlow<FacebookBridgeUiState> = combine(
        manager.observeBridges(),
        localState,
    ) { bridges, local ->
        local.copy(bridges = bridges)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        FacebookBridgeUiState(canScheduleExactAlarms = manager.canScheduleExactAlarms()),
    )

    fun refreshExactAlarmState() {
        localState.update { it.copy(canScheduleExactAlarms = manager.canScheduleExactAlarms()) }
    }

    fun observeHistory(bridgeId: Long): Flow<List<FacebookBridgedPostEntity>> =
        manager.observePublishedPosts(bridgeId, limit = 15)

    fun createBridge(
        rawProfileInput: String,
        syncIntervalMinutes: Int,
        initialBackfill: BridgeInitialBackfill,
        includeSourceLink: Boolean,
        onCreated: () -> Unit,
    ) {
        if (localState.value.creating) return
        localState.update {
            it.copy(
                creating = true,
                creationStep = BridgeCreationStep.FETCHING_PROFILE,
                error = null,
                message = null,
            )
        }
        viewModelScope.launch {
            runCatching {
                manager.createBridge(
                    rawProfileInput = rawProfileInput,
                    syncIntervalMinutes = syncIntervalMinutes,
                    initialBackfill = initialBackfill,
                    includeSourceLink = includeSourceLink,
                    onStep = { step ->
                        localState.update { it.copy(creationStep = step) }
                    },
                )
            }.onSuccess { bridge ->
                localState.update {
                    it.copy(
                        creating = false,
                        creationStep = null,
                        message = "Created bridge & Nostr account for ${bridge.fbName}",
                    )
                }
                onCreated()
            }.onFailure { e ->
                localState.update {
                    it.copy(
                        creating = false,
                        creationStep = null,
                        error = e.message ?: "Could not create Facebook bridge",
                    )
                }
            }
        }
    }

    fun syncNow(bridgeId: Long) {
        if (bridgeId in localState.value.syncingBridgeIds) return
        localState.update {
            it.copy(
                syncingBridgeIds = it.syncingBridgeIds + bridgeId,
                error = null,
            )
        }
        viewModelScope.launch {
            val result = manager.syncBridge(bridgeId, rescheduleAfter = true)
            localState.update { state ->
                state.copy(
                    syncingBridgeIds = state.syncingBridgeIds - bridgeId,
                    message = if (result.error == null) {
                        if (result.postsPublished > 0) {
                            "Published ${result.postsPublished} new post${if (result.postsPublished == 1) "" else "s"} to Nostr"
                        } else {
                            "Checked Facebook — no new posts"
                        }
                    } else null,
                    error = result.error,
                )
            }
        }
    }

    fun refreshProfile(bridgeId: Long) {
        if (bridgeId in localState.value.refreshingBridgeIds) return
        localState.update {
            it.copy(
                refreshingBridgeIds = it.refreshingBridgeIds + bridgeId,
                error = null,
            )
        }
        viewModelScope.launch {
            runCatching { manager.refreshBridgeProfile(bridgeId) }
                .onSuccess { updated ->
                    localState.update {
                        it.copy(
                            refreshingBridgeIds = it.refreshingBridgeIds - bridgeId,
                            message = "Refreshed Nostr profile for ${updated.fbName}",
                        )
                    }
                }
                .onFailure { e ->
                    localState.update {
                        it.copy(
                            refreshingBridgeIds = it.refreshingBridgeIds - bridgeId,
                            error = e.message ?: "Could not refresh profile",
                        )
                    }
                }
        }
    }

    fun setEnabled(bridgeId: Long, enabled: Boolean) {
        viewModelScope.launch {
            manager.setBridgeEnabled(bridgeId, enabled)
            localState.update {
                it.copy(message = if (enabled) "Auto-sync resumed" else "Auto-sync paused")
            }
        }
    }

    fun updateInterval(bridgeId: Long, intervalMinutes: Int) {
        viewModelScope.launch {
            manager.updateSyncInterval(bridgeId, intervalMinutes)
            localState.update {
                it.copy(message = "Sync interval updated to ${formatInterval(intervalMinutes)}")
            }
        }
    }

    fun setIncludeSourceLink(bridgeId: Long, include: Boolean) {
        viewModelScope.launch {
            manager.setIncludeSourceLink(bridgeId, include)
        }
    }

    fun deleteBridge(bridgeId: Long, deleteNostrAccount: Boolean) {
        viewModelScope.launch {
            manager.deleteBridge(bridgeId, deleteNostrAccount)
            localState.update {
                it.copy(
                    message = if (deleteNostrAccount) {
                        "Bridge and mirrored Nostr account removed"
                    } else {
                        "Bridge removed (Nostr account kept)"
                    },
                )
            }
        }
    }

    fun copyNpub(hexPubkey: String) {
        val npub = runCatching { Nip19.hexToNpub(hexPubkey) }.getOrDefault(hexPubkey)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Nostr npub", npub))
        localState.update { it.copy(message = "Copied npub to clipboard") }
    }

    fun clearBanner() {
        localState.update { it.copy(message = null, error = null) }
    }

    companion object {
        fun formatInterval(minutes: Int): String = when {
            minutes < 60 -> "$minutes min"
            minutes % 1440 == 0 -> {
                val d = minutes / 1440
                if (d == 1) "24 hrs" else "$d days"
            }
            minutes % 60 == 0 -> {
                val h = minutes / 60
                if (h == 1) "1 hr" else "$h hrs"
            }
            else -> "${minutes / 60}h ${minutes % 60}m"
        }
    }
}
