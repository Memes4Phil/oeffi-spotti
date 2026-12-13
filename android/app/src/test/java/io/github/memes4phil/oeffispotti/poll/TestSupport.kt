package io.github.memes4phil.oeffispotti.poll

import io.github.memes4phil.oeffispotti.core.engine.PollInput
import io.github.memes4phil.oeffispotti.core.engine.PollResult
import io.github.memes4phil.oeffispotti.core.engine.PollSink
import io.github.memes4phil.oeffispotti.core.engine.PollSummary
import java.io.File
import org.junit.Assume.assumeTrue

/**
 * A clock driven by a time source (normally the virtual time of runTest).
 * [elapsedOffset] models time the CPU slept through, which coroutine delays do not see.
 */
class FakeClock(
    private val source: () -> Long,
    var elapsedOffset: Long = 0L,
    var wallBase: Long = WALL_BASE,
    var bootCount: Int = 1,
) : Clock {
    override fun elapsed(): Long = source() + elapsedOffset
    override fun wall(): Long = wallBase + elapsed()
    override fun boot(): Int = bootCount

    companion object {
        /** 2026-12-12T15:00:00Z; any fixed value works. */
        const val WALL_BASE = 1_797_087_600_000L
    }
}

/** In-memory gate store that counts commits and can be told to fail. */
class MemGateStore : GateStore {
    val map = HashMap<String, GateStamp>()
    var commits = 0
    var failWrites = false

    override fun load(key: String): GateStamp? = map[key]

    override fun commit(key: String, stamp: GateStamp): Boolean {
        if (failWrites) return false
        commits++
        map[key] = stamp
        return true
    }
}

/** The recorded fixtures of 2026-12-12; the folder comes from the system property fixtures.dir. */
object Fixtures {
    private const val RUN = "raw/20261212T1657"

    fun file(path: String): File {
        val dir = System.getProperty("fixtures.dir")
        check(!dir.isNullOrBlank()) { "system property fixtures.dir is not set" }
        return File(dir, "$RUN/$path")
    }

    fun text(path: String): String = file(path).readText(Charsets.UTF_8)

    /** ÖBB files are git-ignored: a test that needs one is skipped when it is absent. */
    fun oebb(path: String): String {
        val f = file("oebb/$path")
        assumeTrue("ÖBB fixture absent (git-ignored): oebb/$path", f.isFile)
        return f.readText(Charsets.UTF_8)
    }
}

/** A sink that keeps every poll it is handed and answers with [summary]. */
class RecordingSink(private val summary: (PollInput) -> PollSummary = { PollSummary(newIncidents = 0, events = 0) }) : PollSink {
    val inputs = ArrayList<PollInput>()

    override suspend fun onPoll(input: PollInput): PollSummary {
        inputs += input
        return summary(input)
    }

    /** One line per poll: "wl ok 113", "wl refused http_403", "oebb noAnswer ConnectException", "wl skipped gate", "wl cancelled". */
    fun lines(): List<String> = inputs.map { "${it.source.token} ${describe(it.result)}" }

    companion object {
        fun describe(result: PollResult): String = when (result) {
            is PollResult.Ok -> "ok ${result.answer.items.size}"
            is PollResult.Refused -> "refused ${result.why}"
            is PollResult.NoAnswer -> "noAnswer ${result.why}"
            is PollResult.Skipped -> "skipped ${result.why}"
            PollResult.Cancelled -> "cancelled"
        }
    }
}
