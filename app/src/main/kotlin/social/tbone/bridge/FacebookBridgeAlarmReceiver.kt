package social.tbone.bridge

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Receives periodic [AlarmManager] wakeups for Facebook bridges and handles
 * reboot / app-update / clock-change events so scheduled sync alarms survive
 * device restarts.
 */
@AndroidEntryPoint
class FacebookBridgeAlarmReceiver : BroadcastReceiver() {

    @Inject lateinit var bridgeManager: FacebookBridgeManager

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Timber.e(throwable, "fb-bridge: uncaught exception in FacebookBridgeAlarmReceiver")
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            FacebookBridgeAlarmScheduler.ACTION_SYNC_ALARM -> {
                val bridgeId = intent.getLongExtra(FacebookBridgeAlarmScheduler.EXTRA_BRIDGE_ID, -1L)
                if (bridgeId <= 0L) return

                val serviceIntent = FacebookBridgeSyncService.intentForBridge(context, bridgeId)
                val startedService = runCatching {
                    ContextCompat.startForegroundService(context, serviceIntent)
                    true
                }.onFailure { err ->
                    Timber.w(err, "fb-bridge: FGS start blocked for bridge=%d; falling back to receiver coroutine", bridgeId)
                }.getOrDefault(false)

                if (!startedService) {
                    val pending = goAsync()
                    CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler).launch {
                        try {
                            bridgeManager.syncBridge(bridgeId, rescheduleAfter = true)
                        } finally {
                            pending.finish()
                        }
                    }
                }
            }

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> {
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler).launch {
                    try {
                        bridgeManager.rescheduleAllEnabledBridges()
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
