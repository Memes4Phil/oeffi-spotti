package io.github.memes4phil.oeffispotti.core.display

import kotlinx.coroutines.flow.Flow

/** Read side for the screens; implemented by the store. Every flow emits after a poll was committed. */
interface IncidentReads {
    val board: Flow<BoardModel>
    val health: Flow<List<SourceHealth>>
    fun feed(filter: FeedFilter, limit: Int = 200): Flow<List<FeedRow>>
    fun incident(id: String): Flow<IncidentDetail?>
}
