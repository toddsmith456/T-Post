package social.tbone.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import social.tbone.db.ScheduledNoteEntity
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules and cancels Android [AlarmManager] wakeups (`RTC_WAKEUP`) for both:
 *  - individual Scheduled Notes ([scheduleNote])
 *  - the Dead Man's Switch inactivity deadline ([scheduleDeadManDeadline])
 *
 * Uses exact alarms (`setExactAndAllowWhileIdle`) when permitted, with an
 * automatic fallback to `setAndAllowWhileIdle` on API 31+ if exact-alarm
 * permission is revoked.
 */
@Singleton
class ScheduledNoteAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun scheduleNote(noteId: Long, triggerAtMillis: Long) {
        val target = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val pi = notePendingIntent(noteId, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        setAlarm(target, pi, "scheduled-note#$noteId")
    }

    fun cancelNote(noteId: Long) {
        val pi = notePendingIntent(noteId, PendingIntent.FLAG_NO_CREATE) ?: return
        alarmManager.cancel(pi)
        pi.cancel()
        Timber.i("schedule-alarm: cancelled scheduled-note#%d", noteId)
    }

    fun scheduleDeadManDeadline(deadlineMillis: Long) {
        if (deadlineMillis <= 0L) {
            cancelDeadManDeadline()
            return
        }
        val target = deadlineMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val pi = dmsPendingIntent(PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        setAlarm(target, pi, "dead-man-switch")
    }

    fun cancelDeadManDeadline() {
        val pi = dmsPendingIntent(PendingIntent.FLAG_NO_CREATE) ?: return
        alarmManager.cancel(pi)
        pi.cancel()
        Timber.i("schedule-alarm: cancelled dead-man-switch alarm")
    }

    fun cancelAll(notes: List<ScheduledNoteEntity>) {
        notes.forEach { cancelNote(it.id) }
        cancelDeadManDeadline()
    }

    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    // ── Internals ────────────────────────────────────────────────────────────

    private fun setAlarm(triggerAtMillis: Long, pi: PendingIntent, label: String) {
        val canExact = canScheduleExactAlarms()
        try {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
            Timber.i("schedule-alarm: armed %s for %d (exact=%b)", label, triggerAtMillis, canExact)
        } catch (se: SecurityException) {
            Timber.w(se, "schedule-alarm: exact alarm denied for %s, falling back", label)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    private fun notePendingIntent(noteId: Long, flags: Int): PendingIntent? {
        val intent = Intent(context, ScheduledNoteAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_NOTE_ALARM
            putExtra(EXTRA_NOTE_ID, noteId)
        }
        val requestCode = NOTE_REQUEST_CODE_BASE + (noteId.toInt() and 0x0FFF_FFFF)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun dmsPendingIntent(flags: Int): PendingIntent? {
        val intent = Intent(context, ScheduledNoteAlarmReceiver::class.java).apply {
            action = ACTION_DMS_DEADLINE_ALARM
        }
        return PendingIntent.getBroadcast(
            context,
            DMS_REQUEST_CODE,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_SCHEDULED_NOTE_ALARM = "social.tpost.SCHEDULED_NOTE_ALARM"
        const val ACTION_DMS_DEADLINE_ALARM = "social.tpost.DMS_DEADLINE_ALARM"
        const val EXTRA_NOTE_ID = "scheduled_note_id"

        private const val DMS_REQUEST_CODE = 699_999
        private const val NOTE_REQUEST_CODE_BASE = 700_000
    }
}
