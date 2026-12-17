package io.github.memes4phil.oeffispotti.departures.times

import io.github.memes4phil.oeffispotti.departures.DepartureTimes
import io.github.memes4phil.oeffispotti.departures.TimesRequest
import io.github.memes4phil.oeffispotti.departures.TimesSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Asks nobody and knows nothing: what [io.github.memes4phil.oeffispotti.poll.Graph] holds until the app has started. */
object NoTimes : DepartureTimes {
    override val times: StateFlow<TimesSnapshot> = MutableStateFlow(TimesSnapshot())
    override fun watch(request: TimesRequest) = Unit
    override fun stop() = Unit
    override fun refresh() = Unit
}
