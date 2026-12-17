package io.github.memes4phil.oeffispotti.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import io.github.memes4phil.oeffispotti.ui.model.StopLabels
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads the shipped stop names once. */
object StopLabelStore {
    @Volatile
    var loaded: StopLabels? = null
        private set

    /** Without the file the screens show the number of stops, as they do until it is read. */
    suspend fun load(context: Context): StopLabels = loaded ?: withContext(Dispatchers.IO) {
        try {
            StopLabels.parse(context.assets.open("stop-names/names.txt").bufferedReader(Charsets.UTF_8).use { it.readText() })
        } catch (e: IOException) {
            StopLabels.NONE
        }
    }.also { loaded = it }
}

@Composable
fun rememberStopLabels(): StopLabels {
    val context = LocalContext.current.applicationContext
    val labels by produceState(StopLabelStore.loaded ?: StopLabels.NONE) { value = StopLabelStore.load(context) }
    return labels
}
