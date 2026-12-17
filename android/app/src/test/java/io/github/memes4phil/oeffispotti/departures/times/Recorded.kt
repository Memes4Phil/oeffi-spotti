package io.github.memes4phil.oeffispotti.departures.times

import java.io.File
import org.junit.Assume.assumeTrue

/** Recorded answers for the departures; the folder comes from the system property fixtures.dir. */
internal object Recorded {
    private fun file(run: String, path: String): File {
        val dir = System.getProperty("fixtures.dir")
        check(!dir.isNullOrBlank()) { "system property fixtures.dir is not set" }
        return File(dir, "raw/$run/$path")
    }

    /** 2026-12-16, shortly after 23:00. */
    fun evening(path: String): String = file("20261216T2255", path).readText()

    /** 2026-12-12, about 17:00. */
    fun first(path: String): String = file("20261212T1657", path).readText()

    /** ÖBB files are git-ignored: a test that needs one is skipped when it is absent. */
    fun oebb(run: String, name: String): String {
        val f = file(run, "oebb/$name")
        assumeTrue("recorded ÖBB answer absent (git-ignored): $name", f.isFile)
        return f.readText()
    }
}
