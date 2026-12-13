package io.github.memes4phil.oeffispotti.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The incident core is pure Kotlin: no Android, no clock, no I/O. This test reads the sources of the
 * package and fails on an import or a call that would break that.
 */
class ForbiddenImportsTest {
    private val allowed = listOf(
        "io.github.memes4phil.oeffispotti.core.",
        "kotlinx.serialization.",
        "java.time.",
        "java.text.Normalizer",
        "java.security.MessageDigest",
    )

    /** The read interface for the screens is the only file that may name a coroutine type. */
    private val allowedIn = mapOf("IncidentReads.kt" to listOf("kotlinx.coroutines.flow.Flow"))

    private val forbiddenCalls = listOf(
        "System.currentTimeMillis", "System.nanoTime", "Instant.now", "LocalDateTime.now", "LocalDate.now", "ZonedDateTime.now",
        "OffsetDateTime.now", "Clock.system", "ZoneId.systemDefault", "java.io.", "java.net.", "java.nio.", "android.", "androidx.",
        "Thread.sleep", "Random",
    )

    private fun sources(): List<File> {
        val root = listOf("src/main/java", "app/src/main/java", "android/app/src/main/java")
            .map { File(it, "io/github/memes4phil/oeffispotti/core") }
            .firstOrNull { it.isDirectory }
        assertTrue("core sources not found from ${File(".").absolutePath}", root != null)
        return root!!.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
    }

    @Test
    fun coreImportsOnlyWhatItMay() {
        val files = sources()
        assertTrue("expected the core sources, found ${files.size} files", files.size >= 25)
        val offences = ArrayList<String>()
        for (file in files) {
            val extra = allowedIn[file.name].orEmpty()
            for (line in file.readLines()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("import ")) continue
                val name = trimmed.removePrefix("import ").substringBefore(" as ").trim()
                if (allowed.none { name.startsWith(it) } && name !in extra) offences += "${file.name}: $name"
            }
        }
        assertEquals(emptyList<String>(), offences)
    }

    @Test
    fun coreReadsNoClockAndDoesNoInputOrOutput() {
        val offences = ArrayList<String>()
        for (file in sources()) {
            file.readLines().forEachIndexed { index, line ->
                val code = line.substringBefore("//").trim()
                if (code.startsWith("*") || code.startsWith("/*") || code.startsWith("import ")) return@forEachIndexed
                for (call in forbiddenCalls) if (code.contains(call)) offences += "${file.name}:${index + 1}: $call"
            }
        }
        assertEquals(emptyList<String>(), offences)
    }
}
