package io.github.memes4phil.oeffispotti.ui

import android.content.Context
import io.github.memes4phil.oeffispotti.poll.Graph
import io.github.memes4phil.oeffispotti.ui.model.Star
import io.github.memes4phil.oeffispotti.ui.model.Stars
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The starred lines. They tell where someone lives and works, so the file lies in the folder that Android leaves out
 * of every backup: the stars stay on this phone.
 */
class StarStore(private val file: File, private val scope: CoroutineScope, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val state = MutableStateFlow(read())
    private val lock = Mutex()

    val stars: StateFlow<List<Star>> = state

    /** One tap on the star of a row, see [Stars.tap]. */
    fun tap(star: Star, covering: List<Star>) {
        state.update { Stars.tap(it, star, covering) }
        // Whoever gets the lock last writes the newest state.
        scope.launch(io) { lock.withLock { write(state.value) } }
    }

    private fun read(): List<Star> = try {
        if (file.isFile) Stars.decode(file.readText()) else emptyList()
    } catch (e: IOException) {
        emptyList()
    }

    /** Through a second file, so that a crash in between leaves the old list. */
    private fun write(stars: List<Star>) {
        val next = File(file.path + ".new")
        try {
            next.writeText(Stars.encode(stars))
            next.renameTo(file)
        } catch (e: IOException) {
            // A full disk: the stars hold until the app ends.
            next.delete()
        }
    }

    companion object {
        private const val FILE = "stars.json"

        @Volatile
        private var one: StarStore? = null

        /** The one store of the process. */
        fun of(context: Context): StarStore = one ?: synchronized(this) {
            one ?: StarStore(File(context.applicationContext.noBackupFilesDir, FILE), Graph.scope).also { one = it }
        }
    }
}
