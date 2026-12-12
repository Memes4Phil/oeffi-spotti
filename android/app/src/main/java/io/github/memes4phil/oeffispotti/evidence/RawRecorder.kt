package io.github.memes4phil.oeffispotti.evidence

import android.content.Context
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Keeps response bodies that showed a change, as material for fixtures:
 * `getExternalFilesDir("raw")/<source>/<yyyyMMdd>T<HHmmss>-<SSS>-<tag>.json` in Vienna time.
 * At most [MAX_FILES] files per source; the oldest are deleted.
 * ÖBB bodies stay on the phone or in git-ignored folders: fixtures/raw/<stamp>/oebb/ is not tracked.
 */
object RawRecorder {
    const val MAX_FILES = 200
    private val stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss-SSS").withZone(ZoneId.of("Europe/Vienna"))

    @Volatile
    private var root: File? = null

    fun init(context: Context) {
        root = context.getExternalFilesDir("raw") ?: File(context.filesDir, "raw")
    }

    /** Returns the written file, or null when nothing could be written. */
    @Synchronized
    fun save(src: String, tag: String, body: String): File? = try {
        val dir = File(root ?: return null, clean(src)).apply { mkdirs() }
        val file = File(dir, "${stamp.format(Instant.now())}-${clean(tag)}.json")
        file.writeText(body, Charsets.UTF_8)
        // Names start with the time stamp, so name order is age order.
        dir.listFiles()?.sortedBy { it.name }?.dropLast(MAX_FILES)?.forEach { it.delete() }
        file
    } catch (e: Exception) {
        null
    }

    private fun clean(text: String): String = text.filter { it.isLetterOrDigit() || it == '_' }.take(40).ifEmpty { "x" }
}
