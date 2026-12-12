package io.github.memes4phil.oeffispotti.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.memes4phil.oeffispotti.evidence.Evidence
import java.time.Instant

/** The start alarm, BOOT_COMPLETED and MY_PACKAGE_REPLACED. The only place an automatic start begins. */
class WatchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            Watch.ACTION_START -> {
                Evidence.trigger("alarm")
                val now = Instant.now()
                val at = intent.getLongExtra(Watch.EXTRA_AT, 0L)
                val wanted = Watch.activeUntil(now) != null
                Evidence.alarmFired(at, if (at > 0) now.toEpochMilli() - at else 0L, wanted)
                if (wanted) Watch.startService(app, "alarm")
                Watch.arm(app, Watch.nextStartAfter(now)) // strictly in the future: no loop
                Watch.refresh(now)
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                Evidence.trigger("boot")
                Watch.reconcile(app, "boot")
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Evidence.trigger("update")
                Watch.reconcile(app, "update")
            }
        }
    }
}
