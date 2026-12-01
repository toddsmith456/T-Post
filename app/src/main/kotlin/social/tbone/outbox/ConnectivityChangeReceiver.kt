package social.tbone.outbox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import dagger.hilt.android.EntryPointAccessors
import timber.log.Timber

/**
 * Dynamically registered (in [BonyApp]) receiver for `CONNECTIVITY_CHANGE`.
 *
 * Why dynamic: `CONNECTIVITY_CHANGE` is a protected implicit broadcast — it
 * cannot be declared in `AndroidManifest.xml` on API 24+. Registering here
 * means the outbox work is re-enqueued the instant the network returns,
 * instead of passively waiting for WorkManager's internal constraint poll
 * (which can be delayed by Doze, battery optimization, etc.).
 *
 * WorkManager still owns execution (constraints, backoff, mutex, foreground
 * service); this receiver simply kicks it immediately on network return.
 */
class ConnectivityChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != ConnectivityManager.CONNECTIVITY_ACTION) return

        Timber.d("outbox: connectivity changed — rescheduling pending outbox work")

        val access = EntryPointAccessors.fromApplication(
            context.applicationContext,
            OutboxSchedulerAccess::class.java,
        )
        access.outboxScheduler().schedulePending()
    }

    companion object {
        val FILTER_ACTIONS = listOf(ConnectivityManager.CONNECTIVITY_ACTION)
    }
}
