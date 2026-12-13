package io.github.memes4phil.oeffispotti.core.display

import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.source.list
import io.github.memes4phil.oeffispotti.core.source.long
import io.github.memes4phil.oeffispotti.core.source.text
import io.github.memes4phil.oeffispotti.core.text.SourceTime

/**
 * The feed as it is shown. Events are stored one row each and shown as stored, except that the lift and
 * escalator events of one poll and type fold into one row. Catch-up rows carry the two polls between
 * which the thing happened, so that the rows of one poll can sit under one header.
 */
object FeedView {
    /** Keeps the order of [events]; a folded row stands where its first event stood. */
    fun rows(events: List<FeedEvent>): List<FeedRow> {
        // The gap of a catch-up poll is written on its NEW events; every catch-up row of that poll shares it.
        val gaps = HashMap<Long, Long>()
        for (event in events) event.detail["pollGapMs"].long()?.let { gaps[event.pollId] = it }
        val out = ArrayList<FeedRow?>()
        val folds = LinkedHashMap<Triple<Long, FeedType, Boolean>, MutableList<FeedEvent>>()
        val slots = HashMap<Triple<Long, FeedType, Boolean>, Int>()
        for (event in events) {
            if (event.category == Category.FACILITY && event.incidentId != null) {
                val key = Triple(event.pollId, event.type, event.catchUp)
                val list = folds.getOrPut(key) { ArrayList() }
                if (list.isEmpty()) {
                    slots[key] = out.size
                    out += null
                }
                list += event
            } else {
                out += row(listOf(event), gaps[event.pollId])
            }
        }
        for ((key, list) in folds) out[slots.getValue(key)] = row(list, gaps[key.first])
        return out.filterNotNull()
    }

    /**
     * The filter presets. ALL: what was meant for the main audience, source and first-start entries, and
     * lifts; nothing hidden, no escalators, no planned items. DISRUPTIONS: unplanned. PLANNED: works.
     * FACILITIES: lifts and escalators. Hidden events (outside Vienna) pass no filter.
     */
    fun matches(filter: FeedFilter, event: FeedEvent): Boolean {
        if (event.audience == Audience.HIDDEN) return false
        return when (filter) {
            FeedFilter.ALL -> event.audience == Audience.MAIN || event.audience == Audience.SYSTEM ||
                (event.category == Category.FACILITY && event.kind == Kind.LIFT)
            FeedFilter.DISRUPTIONS -> event.category == Category.DISRUPTION
            FeedFilter.PLANNED -> event.category == Category.WORKS
            FeedFilter.FACILITIES -> event.category == Category.FACILITY
        }
    }

    private fun row(group: List<FeedEvent>, gap: Long?): FeedRow {
        val first = group.first()
        val single = group.size == 1
        // A folded row keeps "ended between" only when all its events agree on it.
        val between = group.map { e -> e.detail["endedBetween"].list().mapNotNull { SourceTime.parseIso(it.text()) } }
            .distinct().singleOrNull().orEmpty()
        val appeared = first.type == FeedType.NEW || first.type == FeedType.REOPENED || first.type == FeedType.MISSED
        return FeedRow(
            eventIds = group.map { it.id },
            at = first.at,
            type = first.type,
            audience = first.audience,
            incidentId = if (single) first.incidentId else null,
            operator = if (first.incidentId != null) first.source.operator else null,
            source = first.source,
            kind = first.kind.takeIf { kind -> group.all { it.kind == kind } },
            lines = group.flatMap { it.lines }.distinct(),
            title = if (single) first.title else null,
            severity = group.mapNotNull { it.severity }.maxOrNull(),
            catchUp = first.catchUp,
            seenBetween = if (first.catchUp && appeared && gap != null) Pair(first.at - gap, first.at) else null,
            facets = if (single) first.detail["facets"].list().mapNotNull { it.text() } else emptyList(),
            endedBetween = if (between.size == 2) Pair(between[0], between[1]) else null,
            evidence = if (single) EndEvidence.entries.firstOrNull { it.name == first.detail["evidence"].text() } else null,
            count = group.size,
        )
    }
}
