package social.tbone.schedule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import social.tbone.R
import timber.log.Timber
import javax.inject.Inject

/**
 * Short-lived foreground service (`dataSync`) that wakes the device via a brief
 * partial wake lock to publish due Scheduled Notes or fire an expired Dead
 * Man's Switch deadline, then stops itself cleanly.
 */
@AndroidEntryPoint
class ScheduledNotePublishService : Service() {

    @Inject lateinit var manager: ScheduledNoteManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val mode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_RESCHEDULE
        val noteId = intent?.getLongExtra(EXTRA_NOTE_ID, -1L) ?: -1L

        val notif = buildNotification(
            if (mode == MODE_DMS) "Checking background tasks…" else "Publishing scheduled note…",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        val wakeLock = runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TPost:ScheduledNotePublish").apply {
                acquire(2 * 60_000L)
            }
        }.getOrNull()

        serviceScope.launch {
            try {
                when (mode) {
                    MODE_SCHEDULED -> {
                        if (noteId > 0L) {
                            manager.publishNote(noteId)
                        }
                        manager.publishDueScheduledNotes()
                    }
                    MODE_DMS -> {
                        manager.fireDeadManSwitchIfExpired()
                    }
                    else -> {
                        manager.rescheduleAllPending()
                    }
                }
            } catch (t: Throwable) {
                Timber.e(t, "schedule-service: error handling mode=%s", mode)
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Scheduled Notes",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Background publishing for scheduled notes"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("T-Post")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

    companion object {
        private const val CHANNEL_ID = "tpost_scheduled_notes"
        private const val NOTIF_ID = 42_109
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_NOTE_ID = "note_id"
        private const val MODE_SCHEDULED = "scheduled"
        private const val MODE_DMS = "dms"
        private const val MODE_RESCHEDULE = "reschedule"

        fun startPublishScheduled(context: Context, noteId: Long) {
            val intent = Intent(context, ScheduledNotePublishService::class.java).apply {
                putExtra(EXTRA_MODE, MODE_SCHEDULED)
                putExtra(EXTRA_NOTE_ID, noteId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startCheckDeadManSwitch(context: Context) {
            val intent = Intent(context, ScheduledNotePublishService::class.java).apply {
                putExtra(EXTRA_MODE, MODE_DMS)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startRescheduleAll(context: Context) {
            val intent = Intent(context, ScheduledNotePublishService::class.java).apply {
                putExtra(EXTRA_MODE, MODE_RESCHEDULE)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
