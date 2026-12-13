package io.github.memes4phil.oeffispotti.store

import io.github.memes4phil.oeffispotti.core.display.HealthHour
import io.github.memes4phil.oeffispotti.core.engine.IncidentState
import io.github.memes4phil.oeffispotti.core.engine.PartState
import io.github.memes4phil.oeffispotti.core.model.Anomaly
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.golden.ScenarioRunner
import io.github.memes4phil.oeffispotti.store.db.HealthHourRow
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Incident rules, section 10 (b): every entity goes to its rows and back unchanged, first as pure mapping,
 * then through the database. The input is what the engine produced for scenarios that between them have
 * messages, display texts, lifts, escalators, ÖBB messages with stations, ended and reopened parts.
 */
class MappingRoundTripTest {
    private val scenarios = listOf("evening-20261212", "s1-reopen-message", "s7-gap-split", "him-catalog", "him-vanish-return", "su2-headline")
        .map { ScenarioRunner.load(File(ScenarioRunner.expected, it)) }

    private val runs = scenarios.map { ScenarioRunner.run(it) }

    private fun partStates(): List<PartState> = runs.flatMap { run -> run.state.parts() + run.deltas.flatMap { it.parts } }

    private fun incidentStates(): List<IncidentState> =
        runs.flatMap { run -> run.state.incidents() + run.deltas.flatMap { d -> d.incidentStates.map { it.copy(newTimeline = emptyList()) } } }

    @Test
    fun pollsLogAndPayloads() {
        val deltas = runs.flatMap { it.deltas }
        val polls = deltas.map { it.poll }
        assertTrue(polls.any { !it.sent } && polls.any { it.itemsHash != null } && polls.any { it.serverTime == null })
        for (p in polls) assertEquals(p, Mapping.poll(Mapping.pollRow(p)))
        val changes = deltas.flatMap { it.rawChanges }
        assertTrue(changes.map { it.change }.toSet().size >= 3)
        for (c in changes) assertEquals(c, Mapping.rawChange(Mapping.rawChangeRow(c)))
        val payloads = deltas.flatMap { it.payloads }
        assertTrue(payloads.any { it.source == SourceId.OEBB } && payloads.any { it.source == SourceId.WL })
        for (item in payloads) {
            val row = Mapping.payloadRow(item, pollId = 3, at = 42)
            assertEquals(item, Mapping.rawItem(row.source, item.rawId, row.contentHash, row.category, row.json))
        }
    }

    @Test
    fun parts() {
        val all = partStates()
        assertTrue(all.any { !it.part.open } && all.any { it.part.end != null } && all.any { it.part.link.evidence != null })
        for (s in all) {
            val back = Mapping.partState(Mapping.partRow(s, 1), Mapping.memberRows(s))
            assertEquals(s, Mapping.assemble(emptyList(), listOf(back)).parts.single())
        }
    }

    @Test
    fun incidentsWithLinesPlacesAndTimeline() {
        val parts = partStates().associateBy { it.part.id }
        val all = incidentStates()
        assertTrue(all.any { it.incident.stations.isNotEmpty() } && all.any { it.incident.stops.isNotEmpty() })
        assertTrue(all.any { it.incident.end != null } && all.any { it.facets.isNotEmpty() } && all.any { it.stationNames.isNotEmpty() })
        for (s in all) {
            val i = s.incident
            val back = Mapping.incidentState(
                Mapping.incidentRow(s), Mapping.lineRows(i), Mapping.placeRows(s), Mapping.timelineRows(i.id, 9, i.timeline),
            )
            val itsParts = i.parts.map { p -> parts.getValue(p.id) }
            // Parts of other polls of the same run may be newer; the incident is assembled from the ones of its own state.
            val assembled = Mapping.assemble(listOf(back), itsParts.filter { it.incidentId == i.id }).incidents.single()
            assertEquals(s.copy(incident = s.incident.copy(parts = assembled.incident.parts, sources = assembled.incident.sources)), assembled)
            assertEquals(i.lines, back.incident.lines)
            assertEquals(i.stops, back.incident.stops)
            assertEquals(i.stations, back.incident.stations)
            assertEquals(i.timeline, back.incident.timeline)
        }
    }

    @Test
    fun eventsSourcesLineTableAnomaliesAndHours() {
        val events = runs.flatMap { run -> run.deltas.flatMap { it.events } }
        assertTrue(events.map { it.type }.toSet().size >= 5)
        for (e in events) assertEquals(e, Mapping.event(Mapping.eventRow(e)))
        val sources = runs.flatMap { run -> run.state.sourceStates() + run.deltas.map { it.sourceState } }
        assertTrue(sources.any { it.holds.isNotEmpty() } && sources.any { it.outcome == null })
        for (s in sources) assertEquals(s, Mapping.sourceState(Mapping.sourceStateRow(s)))
        val lines = runs.flatMap { it.state.lineTable() }
        assertTrue(lines.isNotEmpty())
        for (l in lines) assertEquals(l, Mapping.lineRef(Mapping.lineRefRow(l)!!))
        val anomalies = runs.flatMap { run -> run.deltas.flatMap { it.anomalies } } +
            listOf(Anomaly(SourceId.WL, "R1-2", "kurz_name_shape", 5), Anomaly(SourceId.OEBB, null, "shape_changed", 6))
        for (a in anomalies) assertEquals(a, Mapping.anomaly(Mapping.anomalyRow(a, a.pollId).copy(id = 1)))
        val hour = Mapping.healthHour(HealthHourRow("wl", 3_600_000, 1, 2, 3, 4, 5, 6, 7_000))
        assertEquals(HealthHour(3_600_000, 1, 2, 3, 4, 5, 6, 7_000), hour)
    }

    /** The same through Room: what a run stores is what the engine holds. */
    @Test
    fun throughTheDatabase() = runBlocking {
        for ((scenario, live) in scenarios.zip(runs)) {
            StoreRun().use { run ->
                run.run(scenario.steps, reloadBetweenPolls = false)
                assertEquals(scenario.name, emptyList<String>(), run.errors)
                val stored = run.storedState()
                assertEquals(scenario.name, live.state.incidents(), stored.incidents())
                assertEquals(scenario.name, live.state.parts().sortedBy { it.part.id }, stored.parts().sortedBy { it.part.id })
                assertEquals(scenario.name, live.state.sourceStates(), stored.sourceStates())
                assertEquals(scenario.name, live.state.lineTable(), stored.lineTable())
                assertEquals(scenario.name, SourceId.entries.flatMap { live.state.currentItems(it) }, SourceId.entries.flatMap { stored.currentItems(it) })
                assertEquals(scenario.name, live.deltas.flatMap { it.events }, run.store.allEvents())
                assertEquals(scenario.name, live.deltas.flatMap { it.rawChanges }, run.store.allRawChanges())
                assertEquals(scenario.name, live.deltas.filter { it.poll.sent }.map { it.poll }, run.db.read().allPolls().map { Mapping.poll(it) })
                val counters = run.store.counters()
                assertEquals(live.state.nextPollId, counters.nextPollId)
                assertEquals(live.state.nextEventId, counters.nextEventId)
            }
        }
    }
}
