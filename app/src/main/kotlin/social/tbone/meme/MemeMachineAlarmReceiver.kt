package social.tbone.meme

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import timber.log.Timber

/**
 * Receives the single Meme Machine wakeup and boot/time-change broadcasts so
 * the next pending slot is always armed after the device restarts.
 */
class MemeMachineAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        Timber.i("meme-receiver: action=%s", action)

        when (action) {
            MemeMachineAlarmScheduler.ACTION_MEME_MACHINE_ALARM -> {
                MemeMachinePublishService.startPublish(context)
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> {
                MemeMachinePublishService.startReschedule(context)
            }
        }
    }
}
