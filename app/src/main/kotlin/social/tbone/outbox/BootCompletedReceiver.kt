package social.tbone.outbox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import timber.log.Timber
import javax.inject.Inject

/**
 * Manifest-declared receiver for `BOOT_COMPLETED` (and related time-change
 * actions). Restores outbox work after a device reboot, package update, or
 * timezone change — the same recovery pattern [social.tbone.schedule.ScheduledNoteManager]
 * uses for its scheduled notes / Dead Man's Switch alarms.
 *
 * Uses @AndroidEntryPoint so Hilt injects [OutboxScheduler] directly.
 */
@AndroidEntryPoint
class BootCompletedReceiver : BroadcastReceiver() {

    @Inject lateinit var outboxScheduler: OutboxScheduler

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        when {
            action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIMEZONE_CHANGED -> {
                Timber.d("outbox: %s — rescheduling pending outbox work", action)
                outboxScheduler.rescheduleIfPending()
            }
            else -> { /* ignore */ }
        }
    }
}
