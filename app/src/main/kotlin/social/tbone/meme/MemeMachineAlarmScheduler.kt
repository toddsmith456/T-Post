package social.tbone.meme

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import social.tbone.settings.AppSettings
import social.tbone.meme.MemeMachine
import social.tbone.meme.MemeMachineConfig
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules (and cancels) the single wakeup the Meme Machine uses for its next
 * pending slot. The MachineManager re-arms the alarm whenever the configuration
 * or queue changes, and on boot / time change via [MemeMachineAlarmReceiver].
 */
@Singleton
class MemeMachineAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appSettings: AppSettings,
) {
    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /**
     * Computes the next pending slot (today, or a day within the lookahead
     * window) and arms the alarm. If the machine is disabled or the queue is
     * empty, the alarm is cancelled instead.
     *
     * Pending slots that are already past their fire time (the machine was off,
     * the device was killed, the app is only waking up...) are still armed —
     * the alarm fires immediately and [MemeMachineManager.runDueSlots] catches
     * up on them. Silently skipping them was the old behaviour: the machine
     * would hold a queue of pending slots while waiting for tomorrow.
     */
    suspend fun rescheduleNext() {
        val cfg = appSettings.memeMachineConfig.first()
        cancel()
        if (!cfg.enabled || cfg.queue.isEmpty()) return
        if (!cfg.windowIsValid()) return

        val zone = java.time.ZoneId.systemDefault()
        val nowMs = System.currentTimeMillis()
        val nextTime = MemeMachine.nextArmSlot(cfg, nowMs, zone)?.fireAtSec?.let { it * 1000L } ?: return
        schedule(nextTime)
    }

    fun schedule(fireAtMillis: Long) {
        val pi = pendingIntent(PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        // A past target is armed for just now (clamped +5s) so the alarm can
        // catch up the machine on an overdue slot instead of dropping it.
        val target = fireAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        try {
            if (canScheduleExact()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, pi)
            }
            Timber.i("meme-alarm: armed for %d", target)
        } catch (se: SecurityException) {
            Timber.w(se, "meme-alarm: exact alarm denied, falling back")
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, pi)
        }
    }

    fun cancel() {
        val pi = pendingIntent(PendingIntent.FLAG_NO_CREATE) ?: return
        alarmManager.cancel(pi)
        pi.cancel()
        Timber.i("meme-alarm: cancelled")
    }

    private fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    private fun pendingIntent(flags: Int): PendingIntent? {
        val intent = Intent(context, MemeMachineAlarmReceiver::class.java).apply {
            action = ACTION_MEME_MACHINE_ALARM
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_MEME_MACHINE_ALARM = "social.tpost.MEME_MACHINE_ALARM"
        private const val REQUEST_CODE = 555_000
    }
}
