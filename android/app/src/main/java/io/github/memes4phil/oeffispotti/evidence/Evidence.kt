package io.github.memes4phil.oeffispotti.evidence

import android.content.Context
import io.github.memes4phil.oeffispotti.poll.Clock
import io.github.memes4phil.oeffispotti.poll.HttpLine
import io.github.memes4phil.oeffispotti.poll.OebbConfig
import io.github.memes4phil.oeffispotti.poll.Tick
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Evidence log of phase 0, kept in phase 1.
 *
 * Where: `getExternalFilesDir("evidence")/evidence-YYYYMMDD.jsonl`, one file per Vienna calendar day,
 * one JSON object per line, appended and closed per line. Ids, counts, codes and class names only:
 * no message text of any source and no exception messages.
 *
 * Every line:
 * - `t`   long    wall clock when the line was written, epoch ms
 * - `up`  long    elapsedRealtime in ms (counts deep sleep, restarts at 0 on boot)
 * - `ev`  string  event name, one of the names below
 *
 * `proc_start`: the process started (written in Application.onCreate)
 * - `ver` string versionName · `sdk` int · `boot` int boot count
 * - `sr` int process start reason of the system (ApplicationStartInfo.getReason, API 35+; -1 unknown)
 * - `notif` bool notifications enabled · `exempt` bool battery-optimisation exemption
 * - `exact` bool exact alarms allowed · `bucket` int standby bucket
 * - `was_watch` long start (epoch ms) of a watch session that the previous process did not end itself; 0 none
 * - `suppressed` bool this start suppressed watch mode because the user stopped the app while it watched
 * - `exits` array of ApplicationExitInfo rows not logged before: `ts` long epoch ms, `reason` int,
 *   `rname` string, `status` int, `imp` int importance, `desc` string (system text, at most 80 chars)
 *
 * `proc_trig`: what ran first in the process
 * - `trig` string: alarm | boot | update | svc | work | ui
 *
 * `reconcile`: desired state recomputed
 * - `trig` string: proc_start | boot | update | work | settings | svc_destroy | ui_stop
 * - `until` long epoch ms a watch session is wanted until; 0 not wanted
 * - `run` bool foreground service running · `mode` string idle | watching | suppressed | refused
 *
 * `alarm_armed`: the single start alarm was set or cancelled
 * - `at` long epoch ms; 0 = cancelled · `in` long ms from now · `exact` bool (false = inexact fallback)
 *
 * `alarm_fired`
 * - `at` long epoch ms it was set for · `late` long ms (late_ms) · `want` bool a session is wanted now
 *
 * `health`
 * - `what` string: exact_alarm_lost · `cls` string exception class
 *
 * `svc`: foreground service
 * - `act` string started | stopped | refused
 * - `why` string — started: origin (alarm | foreground | ui | sticky | unknown) · stopped: reason
 *   (user | not_wanted | window_end | fgs_timeout | destroyed) · refused: exception class
 * - `site` string, refused only: alarm | foreground | ui | service
 * - `again` bool, started only: the service was already running
 *
 * `tick`: one pass of the 30 s loop, written before its poll
 * - `seq` long, 0 at each loop start · `late` long ms behind its 30 s slot (late_ms), skipped slots included
 * - `missed` long slots skipped before this tick (late / 30 000)
 * - `hold` array of string: watch, ui
 * - `scr` bool screen on · `idle` bool deep Doze · `lidle` bool light Doze · `psave` bool battery saver
 * - `net` string wifi | cell | vpn | other | unvalidated | none
 * - `batt` int percent · `uah` int charge counter in µAh · `chg` bool charging
 *
 * `http`: one call at a rate gate
 * - `key` string wl | oebb:HimSearch | oebb:config | oebb:StationBoard | oebb:LocGeoPos
 * - `out` string ok | refused (answered, but no usable data) | failed (no HTTP answer) |
 *   skip (nothing sent) | cancel (caller cancelled after the gate opened; a request may have left)
 * - `why` string reason token, "" for ok and cancel
 *   - refused: http_<status>, non_json; wl: mc_<messageCode>, no_data;
 *     oebb:HimSearch: timeout_wl_ok, err_<code>, no_svc, svc_<code>; oebb:config: no_keys
 *   - failed: exception class name, or gate_timeout
 *   - skip: gate (not open within the allowed wait) | clock | store
 * - `wait` long gate_wait_ms; for skip the ms the gate would have stayed closed
 * - `dur` long dur_ms · `st_up`, `end_up` long elapsedRealtime at request start and end (0 for skip)
 * - `code` int HTTP status, 0 none · `bytes` int body size · `items` int · `new` int new incidents (NEW events) of this poll
 * - `fails` int consecutive failures after this call · `next` long epoch ms next allowed start
 *   Minimum Wiener Linien gap: over the `wl` lines with out != skip, st_up of a line minus end_up of the
 *   line before it. `up` values compare only within one boot (`boot` in proc_start); across boots use
 *   `t` - (`up` - `st_up`) and `t` - (`up` - `end_up`).
 *
 * `delta`: a stored poll whose item list changed (an item appeared, changed or went)
 * - `src` string wl | oebb · `poll` long poll id · `out` string OK | PARTIAL · `items` int items delivered
 * - `appeared`, `changed`, `gone` int log rows of the poll · `events` int feed events · `new` int NEW events
 *
 * `raw`: a response body was saved (a healthy answer whose content changed, or the first refusal of a kind)
 * - `src` string · `file` string · `bytes` long
 *
 * `oebb_cfg`: the live ÖBB config differs from the built-in values
 * - `diff` array of string: aid | ver | ext · `ver` string · `ext` string
 *
 * `work`: the 15-minute worker ran
 * - `gap` long ms since its previous run, -1 unknown · `act` string skip_watch_active | skip_ui_active | poll
 * - `bucket` int standby bucket
 *
 * `doze`: a sampled idle state differs from the previous sample
 * - `idle` bool · `lidle` bool · `psave` bool · `scr` bool · `from` string tick | work
 *
 * `err`: an exception was caught where none is expected
 * - `where` string: tick | work | proc_start | periodic_ensure | refresh | sink_<src> |
 *   store_load | store_write | store_prune | engine_apply | times
 * - `cls` string exception class
 */
object Evidence {
    private val day = DateTimeFormatter.ofPattern("uuuuMMdd").withZone(ZoneId.of("Europe/Vienna"))
    private val lock = Any()

    @Volatile
    private var dir: File? = null

    @Volatile
    private var clock: Clock? = null

    @Volatile
    private var triggered = false

    /** Until this is called every line is dropped, which is what unit tests get. */
    fun init(context: Context, clock: Clock) {
        this.clock = clock
        dir = context.getExternalFilesDir("evidence") ?: File(context.filesDir, "evidence")
    }

    fun log(ev: String, fields: JsonObjectBuilder.() -> Unit = {}) {
        val folder = dir ?: return
        val clock = clock ?: return
        try {
            val now = clock.wall()
            val line = buildJsonObject {
                put("t", now)
                put("up", clock.elapsed())
                put("ev", ev)
                fields()
            }.toString() + "\n"
            synchronized(lock) {
                folder.mkdirs()
                val file = File(folder, "evidence-${day.format(Instant.ofEpochMilli(now))}.jsonl")
                FileOutputStream(file, true).use { it.write(line.toByteArray(Charsets.UTF_8)) }
            }
        } catch (e: Exception) {
            // Logging never takes the app down.
        }
    }

    fun procStart(
        ver: String, sdk: Int, boot: Int, startReason: Int, notif: Boolean, exempt: Boolean, exact: Boolean,
        bucket: Int, wasWatch: Long, suppressed: Boolean, exits: List<Probe.Exit>,
    ) = log("proc_start") {
        put("ver", ver)
        put("sdk", sdk)
        put("boot", boot)
        put("sr", startReason)
        put("notif", notif)
        put("exempt", exempt)
        put("exact", exact)
        put("bucket", bucket)
        put("was_watch", wasWatch)
        put("suppressed", suppressed)
        putJsonArray("exits") {
            for (exit in exits) addJsonObject {
                put("ts", exit.ts)
                put("reason", exit.reason)
                put("rname", exit.reasonName)
                put("status", exit.status)
                put("imp", exit.importance)
                put("desc", exit.desc)
            }
        }
    }

    /** First caller per process wins. */
    fun trigger(trig: String) {
        if (triggered) return
        triggered = true
        log("proc_trig") { put("trig", trig) }
    }

    fun reconcile(trig: String, until: Long, running: Boolean, mode: String) = log("reconcile") {
        put("trig", trig)
        put("until", until)
        put("run", running)
        put("mode", mode)
    }

    fun alarmArmed(at: Long, inMs: Long, exact: Boolean) = log("alarm_armed") {
        put("at", at)
        put("in", inMs)
        put("exact", exact)
    }

    fun alarmFired(at: Long, lateMs: Long, wanted: Boolean) = log("alarm_fired") {
        put("at", at)
        put("late", lateMs)
        put("want", wanted)
    }

    fun health(what: String, e: Throwable) = log("health") {
        put("what", what)
        put("cls", e.javaClass.simpleName)
    }

    fun svcStarted(origin: String, again: Boolean) = log("svc") {
        put("act", "started")
        put("why", origin)
        put("again", again)
    }

    fun svcStopped(reason: String) = log("svc") {
        put("act", "stopped")
        put("why", reason)
    }

    fun svcRefused(e: Throwable, site: String) = log("svc") {
        put("act", "refused")
        put("why", e.javaClass.simpleName)
        put("site", site)
    }

    fun tick(tick: Tick, holders: Set<String>, sample: Probe.Sample) = log("tick") {
        put("seq", tick.seq)
        put("late", tick.lateMs)
        put("missed", tick.missed)
        putJsonArray("hold") { holders.sorted().forEach { add(it) } }
        put("scr", sample.screen)
        put("idle", sample.idle)
        put("lidle", sample.lightIdle)
        put("psave", sample.powerSave)
        put("net", sample.net)
        put("batt", sample.battery)
        put("uah", sample.chargeUah)
        put("chg", sample.charging)
    }

    fun http(line: HttpLine) = log("http") {
        put("key", line.key)
        put("out", line.out)
        put("why", line.why)
        put("wait", line.waitMs)
        put("dur", line.durMs)
        put("st_up", line.startUp)
        put("end_up", line.endUp)
        put("code", line.code)
        put("bytes", line.bytes)
        put("items", line.items)
        put("new", line.newIds)
        put("fails", line.fails)
        put("next", line.nextWall)
    }

    fun delta(src: String, poll: Long, out: String, items: Int, appeared: Int, changed: Int, gone: Int, events: Int, new: Int) =
        log("delta") {
            put("src", src)
            put("poll", poll)
            put("out", out)
            put("items", items)
            put("appeared", appeared)
            put("changed", changed)
            put("gone", gone)
            put("events", events)
            put("new", new)
        }

    fun raw(src: String, file: String, bytes: Long) = log("raw") {
        put("src", src)
        put("file", file)
        put("bytes", bytes)
    }

    fun oebbConfig(diff: List<String>, live: OebbConfig) = log("oebb_cfg") {
        putJsonArray("diff") { diff.forEach { add(it) } }
        put("ver", live.ver)
        put("ext", live.ext)
    }

    fun work(gapMs: Long, action: String, bucket: Int) = log("work") {
        put("gap", gapMs)
        put("act", action)
        put("bucket", bucket)
    }

    fun doze(sample: Probe.Sample, from: String) = log("doze") {
        put("idle", sample.idle)
        put("lidle", sample.lightIdle)
        put("psave", sample.powerSave)
        put("scr", sample.screen)
        put("from", from)
    }

    fun err(where: String, e: Throwable) = log("err") {
        put("where", where)
        put("cls", e.javaClass.simpleName)
    }
}
