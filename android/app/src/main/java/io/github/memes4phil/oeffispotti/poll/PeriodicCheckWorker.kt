package io.github.memes4phil.oeffispotti.poll

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.memes4phil.oeffispotti.evidence.Evidence
import io.github.memes4phil.oeffispotti.evidence.Probe
import io.github.memes4phil.oeffispotti.watch.Watch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The 15-minute check outside watch mode, and a restart path for watch mode.
 * While the tick loop runs it returns within milliseconds, so it costs next to no job quota.
 */
class PeriodicCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        try {
            Evidence.trigger("work")
            val prefs = applicationContext.getSharedPreferences("work", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val last = prefs.getLong(KEY_LAST, 0L)
            prefs.edit().putLong(KEY_LAST, now).apply()

            val action = when {
                Ticker.holds("watch") -> "skip_watch_active"
                Ticker.active -> "skip_ui_active"
                else -> "poll"
            }
            Probe.sample("work")
            Evidence.work(gapMs = if (last > 0) now - last else -1, action = action, bucket = Probe.bucket())
            Watch.reconcile(applicationContext, "work")
            if (action == "poll") {
                withTimeoutOrNull(BUDGET_MS) { Graph.poller.pollOnce(maxGateWaitMs = MAX_GATE_WAIT_MS) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Evidence.err("work", e)
        }
        return Result.success()
    }

    private companion object {
        const val KEY_LAST = "last"
        const val BUDGET_MS = 25_000L
        const val MAX_GATE_WAIT_MS = 10_000L
    }
}

object PeriodicCheck {
    private const val NAME = "periodic_check"

    @Volatile
    private var ensured = false

    /** Unique periodic work with KEEP: enqueueing again changes nothing, so once per process is enough. */
    fun ensure(context: Context) {
        if (ensured) return
        ensured = true
        val request = PeriodicWorkRequestBuilder<PeriodicCheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
