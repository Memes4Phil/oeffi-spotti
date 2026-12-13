package io.github.memes4phil.oeffispotti.evidence

import android.content.Context
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Keeps response bodies as material for fixtures and for the phase check of incident rules (section 11):
 * `getExternalFilesDir("raw")/<source>/<yyyyMMdd>T<HHmmss>-<SSS>-<tag>.json` in Vienna time.
 *
 * - A healthy answer is kept when its content differs from the last kept one ([saveIfChanged]); the
 *   content key of the last kept answer per source survives process restarts.
 * - The first body of each kind of refusal is kept ([saveFirst]) while an older one of that kind is not
 *   on the phone.
 * - Files older than [KEEP_DAYS] days are deleted; [MAX_FILES] per source is a hard limit on top.
 *
 * To be switched off once the phase check has passed. ÖBB bodies stay on the phone or in git-ignored
 * folders: fixtures/raw/<stamp>/oebb/ is not tracked.
 */
object RawRecorder {
    const val KEEP_DAYS = 7L
    const val MAX_FILES = 2_000
    private const val DAY_MS = 86_400_000L
    private val stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss-SSS").withZone(ZoneId.of("Europe/Vienna"))

    @Volatile
    private var root: File? = null

    fun init(context: Context) {
        root = context.getExternalFilesDir("raw") ?: File(context.filesDir, "raw")
    }

    /** For tests: a plain folder instead of the app's files. */
    fun initForTest(dir: File) {
        root = dir
    }

    /**
     * Keeps [body] when [contentKey] differs from the key of the last body kept for [src].
     * Returns the written file, or null when nothing was written.
     */
    @Synchronized
    fun saveIfChanged(src: String, contentKey: String, body: String, now: Long = System.currentTimeMillis()): File? = try {
        val base = root ?: return null
        val marker = File(base, "${clean(src)}.last")
        val last = if (marker.isFile) marker.readText(Charsets.UTF_8).trim() else null
        if (last == contentKey) {
            null
        } else {
            val file = write(src, if (last == null) "first" else "change", body, now)
            if (file != null) marker.writeText(contentKey, Charsets.UTF_8)
            file
        }
    } catch (e: Exception) {
        null
    }

    /** Keeps [body] unless a body with the same [tag] is already kept for [src]. */
    @Synchronized
    fun saveFirst(src: String, tag: String, body: String, now: Long = System.currentTimeMillis()): File? = try {
        val dir = File(root ?: return null, clean(src))
        val suffix = "-${clean(tag)}.json"
        if (dir.listFiles()?.any { it.name.endsWith(suffix) } == true) null else write(src, tag, body, now)
    } catch (e: Exception) {
        null
    }

    /** Writes one body and deletes what is too old. */
    private fun write(src: String, tag: String, body: String, now: Long): File? {
        val dir = File(root ?: return null, clean(src)).apply { mkdirs() }
        val file = File(dir, "${stamp.format(Instant.ofEpochMilli(now))}-${clean(tag)}.json")
        file.writeText(body, Charsets.UTF_8)
        clean(dir, now)
        return file
    }

    private fun clean(dir: File, now: Long) {
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val old = now - KEEP_DAYS * DAY_MS
        for (f in files) if ((writtenAt(f) ?: continue) < old) f.delete()
        // Names start with the time stamp, so name order is age order.
        dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.dropLast(MAX_FILES)?.forEach { it.delete() }
    }

    /** The time in the file name; null for a file that was not written here. */
    private fun writtenAt(f: File): Long? = try {
        stamp.parse(f.name.take(STAMP_CHARS), Instant::from).toEpochMilli()
    } catch (e: Exception) {
        null
    }

    private const val STAMP_CHARS = 19

    private fun clean(text: String): String = text.filter { it.isLetterOrDigit() || it == '_' }.take(40).ifEmpty { "x" }
}
