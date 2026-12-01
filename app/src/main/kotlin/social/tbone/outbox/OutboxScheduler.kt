package social.tbone.outbox

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import social.tbone.db.OutboxDao
import social.tbone.security.AppLockManager
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules [OutboxWorker] runs.
 *
 * Three persistent unique works, because a single queue with `REPLACE`
 * semantics cannot honour per-post network preferences (re-queueing a
 * metered-ok post used to silently downgrade a "Wi-Fi only" post's
 * UNMETERED constraint to CONNECTED):
 *
 *  - [WORK_ANY]  CONNECTED  — may only drain posts that accept any network.
 *  - [WORK_WIFI] UNMETERED  — may drain every pending post (its constraint is
 *                            the stricter superset, so draining the rest on
 *                            Wi-Fi is always safe).
 *  - [WORK_NOW]  CONNECTED  — explicit "Send Now" override for exactly one
 *                            post id, so forcing one post never drags along
 *                            other posts the user did not override.
 *
 * Each run serialises on a process-wide mutex inside [OutboxWorker] so two
 * works eligible at the same instant can never double-send a post.
 *
 * Posts parked in WAITING_UNLOCK are left behind when a run finishes while
 * the vault is locked; the unlock listener registered here re-enqueues work
 * the moment the user unlocks — the same pattern [social.tbone.schedule.
 * ScheduledNoteManager] uses for its Dead Man's Switch check-in.
 */
/** Hilt entry point so dynamically-registered receivers can reach OutboxScheduler. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface OutboxSchedulerAccess {
    fun outboxScheduler(): OutboxScheduler
}

@Singleton
class OutboxScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val outboxDao: OutboxDao,
    appLockManager: AppLockManager,
    private val scope: CoroutineScope,
) {
    init {
        appLockManager.registerUnlockListener {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    if (outboxDao.getPendingPosts().isNotEmpty()) schedulePending()
                }.onFailure { Timber.w(it, "outbox: reschedule-on-unlock failed") }
            }
        }
    }

    /**
     * Enqueue the two background works. Called when a post is queued and on
     * app start / unlock whenever anything is still pending. Replacing the
     * works is safe: each re-reads the database on every run.
     */
    fun schedulePending() {
        enqueueUnique(
            name = WORK_ANY,
            networkType = NetworkType.CONNECTED,
            allowUnmetered = false,
            onlyPostId = OutboxWorker.NO_POST_FILTER,
        )
        enqueueUnique(
            name = WORK_WIFI,
            networkType = NetworkType.UNMETERED,
            allowUnmetered = true,
            onlyPostId = OutboxWorker.NO_POST_FILTER,
        )
    }

    /** "Send Now": explicit user override — run this one post right now on whatever network is up. */
    fun triggerImmediate(postId: Long) {
        enqueueUnique(
            name = WORK_NOW,
            networkType = NetworkType.CONNECTED,
            allowUnmetered = true,
            onlyPostId = postId,
        )
    }

    /**
     * Cold-start safety net: if posts are pending but no work is enqueued
     * (upgrade from a version without these works, a crashed run, restored
     * backup), get the queue moving again.
     */
    fun rescheduleIfPending() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (outboxDao.getPendingPosts().isNotEmpty()) schedulePending()
            }.onFailure { Timber.w(it, "outbox: startup reschedule failed") }
        }
    }

    private fun enqueueUnique(
        name: String,
        networkType: NetworkType,
        allowUnmetered: Boolean,
        onlyPostId: Long,
    ) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .build()
        val input = Data.Builder()
            .putBoolean(OutboxWorker.KEY_ALLOW_UNMETERED, allowUnmetered)
            .putLong(OutboxWorker.KEY_ONLY_POST_ID, onlyPostId)
            .build()
        val request = OneTimeWorkRequestBuilder<OutboxWorker>()
            .setConstraints(constraints)
            .setInputData(input)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        internal const val WORK_ANY = "tpost_outbox_sync"
        internal const val WORK_WIFI = "tpost_outbox_sync_wifi"
        internal const val WORK_NOW = "tpost_outbox_sync_now"
    }
}
