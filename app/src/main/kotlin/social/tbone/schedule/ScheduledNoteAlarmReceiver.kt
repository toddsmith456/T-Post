package social.tbone.schedule

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import timber.log.Timber

/**
 * Receives `AlarmManager` wakeups for Scheduled Notes and the Dead Man's Switch
 * deadline, as well as boot / package-replace / time-change broadcasts so
 * pending alarms are always re-armed.
 */
class ScheduledNoteAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        Timber.i("schedule-receiver: action=%s", action)

        when (action) {
            ScheduledNoteAlarmScheduler.ACTION_SCHEDULED_NOTE_ALARM -> {
                val noteId = intent.getLongExtra(ScheduledNoteAlarmScheduler.EXTRA_NOTE_ID, -1L)
                ScheduledNotePublishService.startPublishScheduled(context, noteId)
            }
            ScheduledNoteAlarmScheduler.ACTION_DMS_DEADLINE_ALARM -> {
                ScheduledNotePublishService.startCheckDeadManSwitch(context)
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> {
                ScheduledNotePublishService.startRescheduleAll(context)
            }
        }
    }
}
