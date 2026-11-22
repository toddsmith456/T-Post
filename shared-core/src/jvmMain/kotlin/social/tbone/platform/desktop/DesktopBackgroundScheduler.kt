package social.tbone.platform.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import social.tbone.logging.TLog
import social.tbone.platform.PlatformScheduler
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class DesktopBackgroundScheduler(
    poolSize: Int = 2,
) : PlatformScheduler {

    private val executor = Executors.newScheduledThreadPool(poolSize) { runnable ->
        Thread(runnable, "tpost-scheduler").apply { isDaemon = true }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val futures = ConcurrentHashMap<String, ScheduledFuture<*>>()

    override fun scheduleOneShot(jobId: String, delayMs: Long, action: suspend () -> Unit) {
        cancel(jobId)
        val safeDelay = delayMs.coerceAtLeast(0L)
        val future = executor.schedule(
            {
                futures.remove(jobId)
                scope.launch {
                    runCatching { action() }
                        .onFailure { TLog.w(it, "scheduler: one-shot job %s failed", jobId) }
                }
            },
            safeDelay,
            TimeUnit.MILLISECONDS,
        )
        futures[jobId] = future
    }

    override fun schedulePeriodic(
        jobId: String,
        initialDelayMs: Long,
        intervalMs: Long,
        action: suspend () -> Unit,
    ) {
        require(intervalMs > 0L) { "intervalMs must be > 0" }
        cancel(jobId)
        val safeInitial = initialDelayMs.coerceAtLeast(0L)
        val future = executor.scheduleAtFixedRate(
            {
                scope.launch {
                    runCatching { action() }
                        .onFailure { TLog.w(it, "scheduler: periodic job %s failed", jobId) }
                }
            },
            safeInitial,
            intervalMs,
            TimeUnit.MILLISECONDS,
        )
        futures[jobId] = future
    }

    override fun cancel(jobId: String) {
        futures.remove(jobId)?.cancel(false)
    }

    override fun activeJobIds(): Set<String> = futures.keys.toSet()

    override fun shutdown() {
        futures.values.forEach { it.cancel(false) }
        futures.clear()
        executor.shutdownNow()
        scope.cancel()
    }
}
