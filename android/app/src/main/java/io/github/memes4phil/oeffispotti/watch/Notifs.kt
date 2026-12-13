package io.github.memes4phil.oeffispotti.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.poll.Item
import io.github.memes4phil.oeffispotti.poll.PollOutcome
import io.github.memes4phil.oeffispotti.poll.Source
import io.github.memes4phil.oeffispotti.poll.SourceStatus
import io.github.memes4phil.oeffispotti.poll.TickResult
import java.time.Instant
import java.time.format.DateTimeFormatter

/** What the status notification shows. [until] is epoch ms, 0 for unknown; [tick] is null before the first tick. */
class StatusModel(val until: Long, val tick: TickResult?, val newCount: Int)

/** The three channels and everything that is posted to them. Platform classes only: minSdk is 34. */
object Notifs {
    const val CH_STATUS = "watch_status"
    const val CH_ALERTS = "alerts"
    const val CH_HEALTH = "health"

    const val ID_STATUS = 1
    private const val ID_TAP = 2
    private const val ID_ALERT = 3

    /** More new ids than this in one poll become one summary notification. */
    const val MAX_SINGLE_ALERTS = 3

    private const val PREFS = "notify"
    private const val KEY_ALERTS_ON = "alerts_on"

    /**
     * Whether the app may ring: disruption alerts and the "did not start" notice. Off unless the user
     * turns it on. The silent status line of watch mode does not depend on it, because Android requires
     * that one while the service runs.
     */
    fun alertsOn(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ALERTS_ON, false)

    fun setAlertsOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ALERTS_ON, on).apply()
    }

    /** A source counts as "ok" only while its last healthy answer is younger than this. */
    private const val FRESH_MS = 150_000L
    private val clockTime = DateTimeFormatter.ofPattern("HH:mm").withZone(Windows.ZONE)

    fun ensureChannels(context: Context) {
        fun channel(id: String, name: Int, importance: Int) = NotificationChannel(id, context.getString(name), importance)
        manager(context).createNotificationChannels(
            listOf(
                channel(CH_STATUS, R.string.channel_watch_status, NotificationManager.IMPORTANCE_LOW),
                channel(CH_ALERTS, R.string.channel_alerts, NotificationManager.IMPORTANCE_HIGH),
                channel(CH_HEALTH, R.string.channel_health, NotificationManager.IMPORTANCE_HIGH),
            ),
        )
    }

    /** The ongoing notification of the foreground service. */
    fun status(context: Context, model: StatusModel): Notification {
        val text = statusLine(context, model, System.currentTimeMillis())
        val stop = PendingIntent.getForegroundService(
            context, 0, Intent(context, WatchService::class.java).setAction(Watch.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(context, CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_watch)
            .setContentTitle(context.getString(R.string.watch_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context))
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_watch), context.getString(R.string.watch_stop), stop,
                ).build(),
            )
        // The chronometer counts from the last poll in which both sources were healthy,
        // so staleness stays visible even if the loop hangs.
        val fullOk = model.tick?.let { minOf(it.wl.lastOkAt, it.oebb.lastOkAt) } ?: 0L
        if (fullOk > 0) builder.setWhen(fullOk).setShowWhen(true).setUsesChronometer(true) else builder.setShowWhen(false)
        return builder.build()
    }

    /** "bis 08:30 · WL ok · ÖBB ok · 2 neu". A source without fresh data is never shown as ok. */
    internal fun statusLine(context: Context, model: StatusModel, now: Long): String {
        val parts = ArrayList<String>()
        if (model.until > 0) parts += context.getString(R.string.status_until, time(model.until))
        val tick = model.tick
        when {
            tick == null -> parts += context.getString(R.string.status_starting)
            !tick.online -> parts += context.getString(R.string.status_offline)
            else -> {
                parts += sourcePart(context, R.string.source_wl_short, tick.wl, now)
                parts += sourcePart(context, R.string.source_oebb_short, tick.oebb, now)
            }
        }
        if (model.newCount > 0) parts += context.getString(R.string.status_new, model.newCount)
        return parts.joinToString(" · ")
    }

    private fun sourcePart(context: Context, label: Int, status: SourceStatus, now: Long): String {
        val name = context.getString(label)
        if (status.outcome == PollOutcome.OK && now - status.lastOkAt < FRESH_MS) {
            return context.getString(R.string.status_ok, name)
        }
        var text = if (status.lastOkAt > 0) {
            context.getString(R.string.status_no_data_since, name, time(status.lastOkAt))
        } else {
            context.getString(R.string.status_no_data_yet, name)
        }
        when (status.outcome) {
            PollOutcome.REFUSED -> text += " (${status.why.removePrefix("http_").removePrefix("mc_")})"
            PollOutcome.NO_ANSWER -> text += " (${context.getString(R.string.status_no_answer)})"
            else -> Unit
        }
        if (status.nextAllowedAt > now) text += " · " + context.getString(R.string.status_next_attempt, time(status.nextAllowedAt))
        return text
    }

    /**
     * Alerts for new items, in the source's own German text. Returns the wall time of posting,
     * or 0 when nothing was posted (alerts switched off in the app, or notifications off in Android).
     */
    fun alerts(context: Context, src: Source, fresh: List<Item>): Long {
        val manager = manager(context)
        if (fresh.isEmpty() || !alertsOn(context) || !manager.areNotificationsEnabled()) return 0L
        val title = context.getString(if (src.name == "wl") R.string.source_wl else R.string.source_oebb)
        if (fresh.size > MAX_SINGLE_ALERTS) {
            manager.notify("${src.name}:summary", ID_ALERT, alert(context, title, context.getString(R.string.alert_summary, fresh.size)))
        } else {
            for (item in fresh) manager.notify("${src.name}:${item.id}", ID_ALERT, alert(context, title, src.alertText(item)))
        }
        return System.currentTimeMillis()
    }

    private fun alert(context: Context, title: String, text: String): Notification =
        Notification.Builder(context, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_watch)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()

    /** The system refused an automatic start: opening the app is a user action and starts the service. */
    fun tapToStart(context: Context) {
        // With alerts off the refusal is shown on the app's screen only.
        if (!alertsOn(context)) return
        val notification = Notification.Builder(context, CH_HEALTH)
            .setSmallIcon(R.drawable.ic_stat_watch)
            .setContentTitle(context.getString(R.string.health_refused_title))
            .setContentText(context.getString(R.string.health_refused_text))
            .setCategory(Notification.CATEGORY_ERROR)
            .setOnlyAlertOnce(true) // every retry posts it again; it should ring once
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        manager(context).notify(ID_TAP, notification)
    }

    fun cancelTapToStart(context: Context) = manager(context).cancel(ID_TAP)

    private fun openApp(context: Context): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    private fun time(epochMs: Long): String = clockTime.format(Instant.ofEpochMilli(epochMs))
}
