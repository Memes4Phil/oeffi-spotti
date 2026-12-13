package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.Rules
import io.github.memes4phil.oeffispotti.core.model.Anomaly
import io.github.memes4phil.oeffispotti.core.model.Audience
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.ChangeKind
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.End
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.FeedEvent
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.FirstSeenDetail
import io.github.memes4phil.oeffispotti.core.model.FirstSeenKind
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.LineRef
import io.github.memes4phil.oeffispotti.core.model.Link
import io.github.memes4phil.oeffispotti.core.model.LinkRule
import io.github.memes4phil.oeffispotti.core.model.PartEnd
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.PollOutcomeKind
import io.github.memes4phil.oeffispotti.core.model.PollRecord
import io.github.memes4phil.oeffispotti.core.model.RawChange
import io.github.memes4phil.oeffispotti.core.model.Scope
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.SourceText
import io.github.memes4phil.oeffispotti.core.model.Status
import io.github.memes4phil.oeffispotti.core.model.TimelineEntry
import io.github.memes4phil.oeffispotti.core.source.RawCategory
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.core.source.SourceAnswer
import io.github.memes4phil.oeffispotti.core.source.int
import io.github.memes4phil.oeffispotti.core.source.list
import io.github.memes4phil.oeffispotti.core.source.obj
import io.github.memes4phil.oeffispotti.core.source.path
import io.github.memes4phil.oeffispotti.core.source.text
import io.github.memes4phil.oeffispotti.core.text.Normalize
import io.github.memes4phil.oeffispotti.core.text.SourceTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The reducer: folds one poll after the other into parts, incidents and feed events (incident rules, section 3.2).
 *
 * [apply] is pure with respect to (state, input): it reads no clock and does no I/O, and the same
 * state and input always give the same delta. It advances the state it was given; a caller whose write
 * of the delta fails must throw the engine away and load the state again.
 */
class IncidentEngine(state: EngineState, val rules: Rules = Rules.V1) {
    private val state: EngineState = state
    private val zone = SourceTime.zone(rules)

    fun state(): EngineState = state

    fun apply(input: PollInput): PollDelta = when (val result = input.result) {
        is PollResult.Skipped -> notSent(input, PollOutcomeKind.SKIPPED, result.why, "skipped")
        PollResult.Cancelled -> notSent(input, PollOutcomeKind.CANCELLED, "", "cancelled")
        is PollResult.Refused -> failed(input, PollOutcomeKind.REFUSED, result.why, "refused")
        is PollResult.NoAnswer -> failed(input, PollOutcomeKind.NO_ANSWER, result.why, "noAnswer")
        is PollResult.Ok -> Poll(input, result.answer).run()
    }

    private fun record(input: PollInput, id: Long, outcome: PollOutcomeKind, why: String) = PollRecord(
        id = id, source = input.source, startedAt = input.startedAt, at = input.at, trigger = input.trigger, outcome = outcome, why = why,
        httpCode = input.httpCode, bytes = input.bytes, durationMs = input.durationMs, itemCount = null, skippedItems = 0, itemsHash = null,
        serverTime = null, changed = false, rulesVersion = rules.version, appVersion = input.appVersion,
    )

    /** Skipped and cancelled: nothing is logged and nothing changes; the poll is only counted. */
    private fun notSent(input: PollInput, outcome: PollOutcomeKind, why: String, counter: String) = PollDelta(
        poll = record(input, state.nextPollId++, outcome, why),
        rawChanges = emptyList(), payloads = emptyList(), parts = emptyList(), incidents = emptyList(), events = emptyList(),
        sourceState = state.sourceState(input.source), anomalies = emptyList(), hourCounter = counter,
    )

    /** Refused and no answer: no log row, no part and no incident is touched; only the health of the source changes. */
    private fun failed(input: PollInput, outcome: PollOutcomeKind, why: String, counter: String): PollDelta {
        val src = state.source(input.source)
        val before = src.state
        val pollId = state.nextPollId++
        val fails = before.consecutiveFails + 1
        val events = ArrayList<FeedEvent>()
        var down = before.down
        if (fails >= rules.sourceDownFails && !down) {
            down = true
            events += systemEvent(
                FeedType.SOURCE_DOWN, input.source, input.at, pollId,
                Events.obj("why" to JsonPrimitive(why), "fails" to JsonPrimitive(fails)),
            )
        }
        src.state = before.copy(lastAttemptAt = input.at, outcome = outcome, why = why, consecutiveFails = fails, down = down)
        return PollDelta(
            poll = record(input, pollId, outcome, why),
            rawChanges = emptyList(), payloads = emptyList(), parts = emptyList(), incidents = emptyList(), events = events,
            sourceState = src.state, anomalies = emptyList(), hourCounter = counter,
        )
    }

    private fun systemEvent(type: FeedType, source: SourceId, at: Long, pollId: Long, detail: JsonObject) = FeedEvent(
        id = state.nextEventId++, at = at, pollId = pollId, type = type, source = source, incidentId = null, kind = null, category = null,
        severity = null, audience = Audience.SYSTEM, catchUp = false, wouldNotify = false, notifiedAt = null, title = null,
        lines = emptyList(), detail = detail,
    )

    private class Group(val ref: PartRef) {
        val items = ArrayList<PresentItem>()
    }

    private class ChangedItem(val part: PartRec, val before: RawItem, val now: RawItem)

    /** One successful poll of one source. */
    private inner class Poll(val input: PollInput, val answer: SourceAnswer.Ok) {
        val t = input.at
        val source = input.source
        val src = state.source(source)
        val before = src.state
        val pollId = state.nextPollId++
        val baseline = !before.seeded
        val prevOk = before.lastOkAt
        val catchUp = prevOk != null && t - prevOk > rules.catchUpGapMs

        // Nothing may depend on the order of an answer: items are handled sorted by raw id.
        val items = answer.items.filter { it.source == source }.distinctBy { it.rawId }.sortedBy { it.rawId }
        val previous: Map<String, RawItem> = HashMap(src.prev)

        val events = ArrayList<FeedEvent>()
        val anomalies = ArrayList<Anomaly>()
        val touched = LinkedHashSet<IncRec>()
        val dirtyParts = LinkedHashSet<PartRec>()
        val dirtyIncidents = LinkedHashSet<IncRec>()
        val changedItems = ArrayList<ChangedItem>()
        val created = ArrayList<PartRec>()
        val held = sortedSetOf<String>()

        fun incidentOf(part: PartRec): IncRec? = part.incidentId?.let { state.incidents[it] }

        /** True when the item is new or has other content than in the previous successful poll. */
        fun fresh(item: RawItem): Boolean = previous[item.rawId]?.contentHash != item.contentHash

        fun note(code: String, rawId: String?) {
            anomalies += Anomaly(source, rawId, code, pollId)
        }

        fun dirty(part: PartRec) {
            dirtyParts += part
            incidentOf(part)?.let { dirty(it) }
        }

        fun dirty(incident: IncRec) {
            if (dirtyIncidents.add(incident)) incident.timelineMark = incident.timeline.size
        }

        fun timeline(incident: IncRec, entry: TimelineEntry) {
            dirty(incident)
            incident.timeline += entry
        }

        fun run(): PollDelta {
            answer.anomalies.mapTo(anomalies) { it.copy(source = source, pollId = pollId) }
            if (before.down) events += systemEvent(FeedType.SOURCE_BACK, source, t, pollId, JsonObject(emptyMap()))

            // Guard G1: a category that held items and delivers none is treated as not delivered for a while.
            val counts = items.groupingBy { it.category }.eachCount()
            val holds = HashMap(before.holds)
            for ((category, n) in before.prevCounts) {
                if ((counts[category] ?: 0) == 0 && n >= rules.guardMinItems) {
                    val streak = (holds[category] ?: 0) + 1
                    holds[category] = streak
                    if (streak <= rules.guardHoldPolls) held += category
                }
            }
            for (category in counts.keys) holds[category] = 0
            var outcome = PollOutcomeKind.OK
            var why = ""
            if (held.isNotEmpty()) {
                outcome = PollOutcomeKind.PARTIAL
                why = "held:" + held.joinToString(",")
            }
            if (answer.capped) {
                outcome = PollOutcomeKind.PARTIAL
                why = "cap"
            }

            // Log: appeared, changed, gone against the previous successful poll.
            val changes = ArrayList<RawChange>()
            val payloads = ArrayList<RawItem>()
            val now = items.associateBy { it.rawId }
            for (item in items) {
                val known = previous[item.rawId]
                when {
                    known == null -> {
                        changes += RawChange(pollId, source, item.rawId, ChangeKind.APPEARED, item.contentHash)
                        payloads += item
                    }
                    known.contentHash != item.contentHash -> {
                        changes += RawChange(pollId, source, item.rawId, ChangeKind.CHANGED, item.contentHash)
                        payloads += item
                    }
                    answer.capped -> changes += RawChange(pollId, source, item.rawId, ChangeKind.SEEN, item.contentHash)
                }
            }
            val next = LinkedHashMap<String, RawItem>(now)
            for ((rawId, known) in previous) {
                if (now.containsKey(rawId)) continue
                if (known.category in held || answer.capped) {
                    next[rawId] = known
                    continue
                }
                changes += RawChange(pollId, source, rawId, ChangeKind.GONE, null)
            }
            changes.sortBy { it.rawId }
            src.prev.clear()
            src.prev.putAll(next)
            val prevCounts = HashMap(before.prevCounts)
            if (!answer.capped) {
                for (category in counts.keys + before.prevCounts.keys) if (category !in held) prevCounts[category] = counts[category] ?: 0
            }

            val lineRefs = learnLines()

            // Group the items by part key.
            val groups = LinkedHashMap<String, Group>()
            var oddNames = 0
            var oddFresh = false
            for (item in items) {
                val ref = PartKeys.of(item)
                if (ref.anomaly != null) {
                    if (fresh(item)) note(ref.anomaly, item.rawId)
                    if (ref.anomaly == "kurz_name_shape") {
                        oddNames++
                        oddFresh = oddFresh || fresh(item)
                    }
                }
                groups.getOrPut(ref.key) { Group(ref) }.items += PresentItem(item, ref)
            }
            // More than a fifth of an answer with unknown display names: the source changed its shape.
            if (oddFresh && oddNames * 5 > items.size) note("shape_changed", null)

            openParts(groups)
            lingering(groups)
            newKeys(groups)
            for (part in created) link(part)
            val pending = deriveAll()
            silentChanges(pending)
            emit(pending)

            if (baseline) {
                val mine = state.incidents.values.count { it.source == source && it.createdPollId == pollId }
                events += systemEvent(
                    FeedType.BASELINE, source, t, pollId,
                    Events.obj("incidents" to JsonPrimitive(mine), "rawItems" to JsonPrimitive(items.size)),
                )
            }

            val itemsHash = Normalize.sha256Hex(items.map { it.contentHash }.sorted().joinToString("\n")).take(Rules.CONTENT_HASH_HEX)
            src.state = before.copy(
                seeded = true, lastAttemptAt = t, lastOkAt = t, outcome = outcome, why = why, consecutiveFails = 0, down = false,
                lastItemCount = items.size, lastItemsHash = itemsHash, prevCounts = prevCounts.toSortedMap(), holds = holds.toSortedMap(),
                rulesVersion = rules.version,
            )
            val incidentStates = dirtyIncidents.sortedBy { it.id }.map { incident ->
                incident.toState(state.partsOf(incident), incident.timeline.subList(incident.timelineMark, incident.timeline.size).toList())
            }
            return PollDelta(
                poll = PollRecord(
                    id = pollId, source = source, startedAt = input.startedAt, at = t, trigger = input.trigger, outcome = outcome, why = why,
                    httpCode = input.httpCode, bytes = input.bytes, durationMs = input.durationMs, itemCount = items.size,
                    skippedItems = answer.anomalies.size, itemsHash = itemsHash, serverTime = answer.serverTime,
                    changed = changes.any { it.change != ChangeKind.SEEN }, rulesVersion = rules.version, appVersion = input.appVersion,
                ),
                rawChanges = changes,
                payloads = payloads,
                parts = dirtyParts.sortedWith(EngineState.REC_ORDER).map { it.toState() },
                incidents = incidentStates.map { it.incident },
                events = events,
                sourceState = src.state,
                anomalies = anomalies,
                hourCounter = if (outcome == PollOutcomeKind.OK) "ok" else "partial",
                incidentStates = incidentStates,
                lineRefs = lineRefs,
                okGapMs = prevOk?.let { t - it },
            )
        }

        /** Line id to name: pairs from relatedLinesDetails and from display copies that carry both. */
        private fun learnLines(): List<LineRef> {
            val learned = LinkedHashMap<Int, LineRef>()
            fun learn(id: Int, name: String, type: String?) {
                val known = state.lineTable[id]
                val entry = LineRef(id, name, type ?: known?.takeIf { it.name == name }?.type)
                if (entry != known) {
                    state.lineTable[id] = entry
                    learned[id] = entry
                }
            }
            for (item in items) {
                for (detail in item.json["relatedLinesDetails"].list()) {
                    val o = detail.obj() ?: continue
                    val id = o["lineId"].int()?.takeIf { it != 0 } ?: continue
                    val name = o["lineName"].text()?.takeIf { it.isNotEmpty() } ?: continue
                    learn(id, name, o["vehicleType"].text())
                }
                if (item.category == RawCategory.DISPLAY) {
                    val id = PartKeys.of(item).lineId?.takeIf { it != 0 } ?: continue
                    val name = item.json["relatedLines"].list().firstOrNull().text()?.takeIf { it.isNotEmpty() } ?: continue
                    learn(id, name, null)
                }
            }
            return learned.values.sortedBy { it.id }
        }

        private fun setMembers(part: PartRec, group: Group) {
            val entries = updateMembers(part, group)
            part.presentNow = true
            part.lastSeen = t
            part.miss = 0
            part.firstAbsent = null
            // A message member that was live in the previous successful poll and is missing now is held over once:
            // its lines stay with the message for this poll (two-poll rule, section 2.2, W1).
            val heldOver = if (part.type != PartType.MESSAGE) {
                emptyList()
            } else {
                part.members.values.filter { !it.present }.mapNotNull { m ->
                    previous[m.rawId]?.takeIf { it.json["status"].text() != "resolved" }?.let { PresentItem(it, PartKeys.of(it)) }
                }
            }
            val described = PartFactsBuilder.describe(
                type = part.type, ref = group.ref, present = group.items,
                previous = if (part.hasFacts) part.facts else null,
                minStart = part.minStart,
                rootSeen = part.members.values.any { it.n == 0 },
                maxN = part.members.values.maxOf { it.n },
                lineTable = state.lineTable, rules = rules,
                heldOver = heldOver,
            )
            val oldRule = if (part.hasFacts) part.facts.effectRule else "?"
            part.facts = described.facts
            part.hasFacts = true
            part.minStart = described.minStart ?: part.minStart
            val head = group.items.firstOrNull { it.item.rawId == part.facts.headRawId }?.item
            if (head != null && fresh(head)) {
                for (code in part.facts.notes) note(code, head.rawId)
                // Nothing matched in the effect table: counted, so that the table gets extended.
                if (part.facts.effectRule == null && oldRule != null) note("effect_unmatched", head.rawId)
            }
            addEntries(part, entries)
            dirty(part)
        }

        /** Timeline entries of new members go to the incident, or wait with the part until it has one. */
        private fun addEntries(part: PartRec, entries: List<TimelineEntry>) {
            val incident = incidentOf(part)
            if (incident != null) {
                for (entry in entries) timeline(incident, entry)
            } else if (entries.isNotEmpty()) {
                part.pending = (part.pending ?: ArrayList()).also { it += entries }
            }
        }

        /**
         * The member rows of the items listed in this poll: present, last seen, content. Returns the timeline
         * entries of control-centre items seen for the first time, in order.
         */
        private fun updateMembers(part: PartRec, group: Group): List<TimelineEntry> {
            for (m in part.members.values) m.present = false
            val entries = ArrayList<TimelineEntry>()
            for (p in group.items) {
                val item = p.item
                var member = part.members[item.rawId]
                if (member == null) {
                    member = MemberRec(item.rawId, p.ref.role, p.ref.n, t, t, true, item.contentHash)
                    part.members[item.rawId] = member
                    if (part.type == PartType.MESSAGE) {
                        // A control-centre item seen for the first time, with its text as it was.
                        entries += TimelineEntry(
                            at = t, type = p.ref.role, rawId = item.rawId, n = p.ref.n,
                            sourceAt = SourceTime.wl(item.json.path("time", "created").text()),
                            text = SourceText(title = item.json["title"].text(), body = item.json["description"].text(), headRawId = item.rawId),
                        )
                    }
                } else if (part.open && part.hasFacts && part.type != PartType.DISPLAY) {
                    val known = previous[item.rawId]
                    if (known != null && known.contentHash != item.contentHash) changedItems += ChangedItem(part, known, item)
                }
                member.present = true
                member.lastSeen = t
                member.contentHash = item.contentHash
                member.role = p.ref.role
                member.n = p.ref.n
            }
            entries.sortWith(compareBy<TimelineEntry> { it.n }.thenBy { it.rawId })
            return entries
        }

        /**
         * True for a MESSAGE part whose listed members are all "resolved" while a member that was live at its last
         * sighting is not listed: that member is merely absent, so the part is held over like any absent part
         * instead of ending by source status (section 3.2, step 4).
         */
        private fun liveMemberMissing(part: PartRec, group: Group): Boolean {
            if (group.items.any { it.item.json["status"].text() != "resolved" }) return false
            val listed = group.items.mapTo(HashSet()) { it.item.rawId }
            // Facts stored before the member list existed: the head member was the live one.
            val wereLive = part.facts.liveMembers.ifEmpty { listOf(part.facts.headRawId) }
            return wereLive.any { it !in listed }
        }

        /**
         * Step 3 for a part that is absent in this poll: held over at the first absence, ended at the second.
         * [listed] are members that are listed although the part counts as absent (resolved members of a message
         * whose live member is missing); they keep their present mark.
         */
        private fun absent(part: PartRec, listed: Set<String> = emptySet()) {
            part.presentNow = false
            for (m in part.members.values) m.present = m.rawId in listed
            part.miss++
            if (part.miss == 1) part.firstAbsent = t
            dirty(part)
            if (part.miss >= rules.absentPollsToEnd) {
                val stated = part.facts.fieldEnd
                val firstAbsent = part.firstAbsent
                val afterEnd = stated != null && firstAbsent != null && stated <= firstAbsent
                endPart(part, if (afterEnd) EndEvidence.ABSENT_AFTER_STATED_END else EndEvidence.ABSENT_2, stated, listed = listed)
            }
            incidentOf(part)?.let { touched += it }
        }

        private fun endPart(
            part: PartRec,
            evidence: EndEvidence,
            statedEnd: Long?,
            firstAbsent: Long? = part.firstAbsent,
            listed: Set<String> = emptySet(),
        ) {
            part.open = false
            part.presentNow = false
            part.firstAbsent = firstAbsent
            part.end = PartEnd(t, evidence, statedEnd)
            if (evidence != EndEvidence.SOURCE_STATUS) for (m in part.members.values) m.present = m.rawId in listed
            if (state.openByKey[part.key] === part) state.openByKey.remove(part.key)
            state.endedByKey[part.key] = part
            incidentOf(part)?.let {
                timeline(it, TimelineEntry(at = t, type = "PART_ENDED", part = part.key, evidence = evidence.name))
                touched += it
            }
            dirty(part)
        }

        /** Step 3 and 4: the parts that are open. Groups that continue an open part are taken out of [groups]. */
        private fun openParts(groups: MutableMap<String, Group>) {
            for (part in state.parts.values.filter { it.open && it.source == source }.sortedWith(EngineState.REC_ORDER)) {
                val group = groups[part.key]
                val wasLive = part.facts.live
                if (group != null) {
                    if (part.type == PartType.DISPLAY && part.facts.category == Category.DISRUPTION) {
                        // Present on both sides of a blind gap: every copy was put up while nobody looked.
                        val starts = group.items.mapNotNull { SourceTime.wl(it.item.json.path("time", "start").text()) }
                        if (starts.size == group.items.size && starts.all { it > part.lastSeen + rules.gapSplitMs }) {
                            endPart(part, EndEvidence.GAP_SUPERSEDED, statedEnd = null, firstAbsent = starts.min())
                            continue // the group becomes a new part
                        }
                    }
                    if (part.type == PartType.MESSAGE && wasLive && liveMemberMissing(part, group)) {
                        // Only resolved members are listed and a live one is missing: an absence, not an explicit
                        // end. The facts stay those of the last sighting; the listed members refresh their rows.
                        groups.remove(part.key)
                        addEntries(part, updateMembers(part, group))
                        absent(part, group.items.mapTo(HashSet()) { it.item.rawId })
                        continue
                    }
                    setMembers(part, group)
                    groups.remove(part.key)
                    incidentOf(part)?.let { touched += it }
                    if (part.type == PartType.MESSAGE && !part.facts.live) {
                        if (wasLive) {
                            // Explicit end: every member that was live is listed, and every listed member is "resolved".
                            endPart(part, EndEvidence.SOURCE_STATUS, part.facts.statedEnd)
                        } else {
                            part.open = false
                            if (state.openByKey[part.key] === part) state.openByKey.remove(part.key)
                            state.endedByKey[part.key] = part
                        }
                    }
                } else if (part.rawCategory in held || answer.capped) {
                    // Not delivered: neither present nor absent.
                    part.presentNow = false
                } else {
                    absent(part)
                }
            }
        }

        /** Members of ended parts that are no longer listed lose their present mark. */
        private fun lingering(groups: Map<String, Group>) {
            if (answer.capped) return
            for (part in state.parts.values) {
                if (part.open || part.source != source || part.rawCategory in held || groups.containsKey(part.key)) continue
                if (part.end?.at == t || part.members.values.none { it.present }) continue
                for (m in part.members.values) m.present = false
                dirty(part)
            }
        }

        /** Step 5: keys without an open part continue, reopen or create. */
        private fun newKeys(groups: Map<String, Group>) {
            val fresh = groups.values.sortedWith(compareBy<Group> { EngineState.typeOrder(it.ref.type) }.thenBy { it.ref.key })
            for (group in fresh) {
                val key = group.ref.key
                val old = state.endedByKey[key]?.takeIf { it.source == source && !it.open }
                val allResolved = group.ref.type == PartType.MESSAGE && group.items.all { it.item.json["status"].text() == "resolved" }
                if (old != null) {
                    val window = if (old.type == PartType.MESSAGE || old.type == PartType.HIM) rules.reopenWindowIdMs else rules.reopenWindowTextMs
                    val since = old.firstAbsent ?: old.end?.at ?: old.lastSeen
                    val canReturn = old.end?.evidence != EndEvidence.GAP_SUPERSEDED && t - since <= window
                    if (allResolved && (canReturn || old.members.values.any { it.present })) {
                        // A resolved message that stays listed, or comes back resolved, only refreshes its member rows.
                        for (m in old.members.values) m.present = false
                        for (p in group.items) {
                            val member = old.members.getOrPut(p.item.rawId) { MemberRec(p.item.rawId, p.ref.role, p.ref.n, t, t, true, p.item.contentHash) }
                            member.present = true
                            member.lastSeen = t
                            member.contentHash = p.item.contentHash
                        }
                        dirty(old)
                        continue
                    }
                    if (!allResolved && canReturn) {
                        // Back inside the window: the same part reopens.
                        old.open = true
                        old.end = null
                        state.endedByKey.remove(key)
                        state.openByKey[key] = old
                        setMembers(old, group)
                        incidentOf(old)?.let {
                            touched += it
                            timeline(it, TimelineEntry(at = t, type = "PART_BACK", part = key))
                        }
                        continue
                    }
                    // Later it is a new episode of the key.
                    if (old.members.values.any { it.present }) {
                        for (m in old.members.values) m.present = false
                        dirty(old)
                    }
                }
                if (allResolved) {
                    // Already over when we started, or listed before without ever being seen active: nothing.
                    if (baseline || group.items.none { previous[it.item.rawId] == null }) continue
                }
                val part = PartRec(
                    id = "$key@${SourceTime.stamp(t)}", key = key, type = group.ref.type, source = source,
                    rawCategory = group.items.first().item.category, firstSeen = t, facts = NO_FACTS,
                )
                part.hasFacts = false
                setMembers(part, group)
                if (allResolved) {
                    // First seen already resolved: an incident shorter than the poll gap.
                    part.open = false
                    part.missed = true
                    part.presentNow = false
                    part.end = PartEnd(t, EndEvidence.SOURCE_STATUS, part.facts.statedEnd)
                }
                state.addPart(part)
                created += part
            }
        }

        /** A new part joins an incident by a link rule, or founds one. */
        private fun link(part: PartRec) {
            val hit = Linker.find(part, state, t, rules.gapSplitMs)
            val incident: IncRec
            if (hit != null) {
                incident = hit.incident
                part.incidentId = incident.id
                part.link = Link(hit.rule, t, hit.evidence)
                part.linkPollId = pollId
                incident.partIds += part.id
                timeline(incident, TimelineEntry(at = t, type = "PART_JOINED", part = part.key, rule = hit.rule.name, text = part.text()))
            } else {
                val facts = part.facts
                val kind = when (part.type) {
                    PartType.MESSAGE -> if (facts.lines.isNotEmpty()) Kind.LINE else Kind.STOP
                    PartType.DISPLAY -> if (facts.label != null) Kind.LINE else Kind.STOP
                    PartType.DEVICE -> facts.kind ?: Kind.STOP
                    PartType.HIM -> facts.kind ?: Kind.RAIL
                }
                val firstSeenKind = if (baseline) FirstSeenKind.BASELINE else if (catchUp) FirstSeenKind.CATCH_UP else FirstSeenKind.LIVE
                incident = IncRec(
                    id = "${part.key}@${SourceTime.stamp(t)}", key = part.key, source = source, kind = kind, firstSeen = t,
                    firstSeenDetail = FirstSeenDetail(firstSeenKind, prevOk, prevOk?.let { t - it }),
                    rulesVersion = rules.version,
                )
                incident.createdPollId = pollId
                incident.category = facts.category
                incident.scope = if (part.type == PartType.HIM) facts.scope else Scope.LOCAL
                incident.partIds += part.id
                part.incidentId = incident.id
                part.link = Link(LinkRule.FOUNDER, t, null)
                part.linkPollId = pollId
                state.incidents[incident.id] = incident
                timeline(incident, TimelineEntry(at = t, type = "FIRST_SEEN"))
            }
            part.pending?.let { entries -> for (entry in entries) timeline(incident, entry) }
            part.pending = null
            dirty(part)
            touched += incident
        }

        /** Steps 6 to 8: derive every touched incident, end it or compare its facets. */
        private fun deriveAll(): MutableList<Pending> {
            val pending = ArrayList<Pending>()
            for (incident in touched.sortedBy { it.id }) {
                dirty(incident)
                val facetsBefore = incident.facets
                val wasResolved = incident.status == Status.RESOLVED
                val isNew = incident.createdPollId == pollId
                val all = state.partsOf(incident)
                val live = all.filter { it.open }
                if (live.isEmpty()) {
                    if (wasResolved) continue
                    val missed = isNew && all.isNotEmpty() && all.all { it.missed }
                    if (missed) Derive.derive(incident, all, all, t, rules)
                    val ended = all.filter { it.end?.at == t }
                    // The strongest evidence among the parts that ended in this poll.
                    val evidence = ended.mapNotNull { it.end?.evidence }.minByOrNull { it.ordinal } ?: EndEvidence.ABSENT_2
                    // Stated end and first absence come from the parts that carry this evidence: a part that went
                    // absent before a message was listed "resolved" must not put the absence before the last sight.
                    val deciding = ended.filter { it.end?.evidence == evidence }
                    incident.status = Status.RESOLVED
                    incident.end = End(
                        confirmedAt = t,
                        evidence = evidence,
                        statedEnd = deciding.mapNotNull { it.end?.statedEnd }.maxOrNull(),
                        lastSeen = all.maxOfOrNull { it.lastSeen } ?: t,
                        firstAbsent = deciding.mapNotNull { it.firstAbsent }.maxOrNull(),
                    )
                    when {
                        missed -> pending += Pending(incident, FeedType.MISSED)
                        isNew && baseline -> Unit
                        else -> pending += Pending(incident, FeedType.ENDED)
                    }
                    continue
                }
                Derive.derive(incident, live, all, t, rules)
                if (isNew) {
                    if (!baseline) pending += Pending(incident, FeedType.NEW)
                    continue
                }
                if (wasResolved) {
                    incident.end = null
                    pending += Pending(incident, FeedType.REOPENED)
                    continue
                }
                val facetsNow = incident.facets.orEmpty()
                val diff = Derive.diff(facetsBefore, facetsNow)
                if (diff.isNotEmpty()) {
                    pending += Pending(
                        incident, FeedType.UPDATED, diff,
                        from = diff.mapNotNull { key -> facetsBefore?.get(key)?.let { key to it } }.toMap(),
                        to = diff.mapNotNull { key -> facetsNow[key]?.let { key to it } }.toMap(),
                    )
                }
                if (incident.prevStatus == Status.PLANNED && incident.status == Status.ACTIVE) pending += Pending(incident, FeedType.STARTED)
            }
            return pending
        }

        /**
         * Changes of known items that are not news: a changed text is kept as TEXT_CHANGED; when the
         * incident writes no event in this poll the names of the changed fields are kept as SILENT_CHANGE.
         * Per-stop copies of display texts write no entries.
         */
        private fun silentChanges(pending: List<Pending>) {
            val withEvent = pending.mapTo(HashSet()) { it.inc.id }
            for (change in changedItems.sortedBy { it.now.rawId }) {
                val incident = incidentOf(change.part) ?: continue
                if (change.before.json.isEmpty()) continue
                val titleKey = if (change.part.type == PartType.HIM) "head" else "title"
                val bodyKey = if (change.part.type == PartType.HIM) "text" else "description"
                if (change.part.type != PartType.DEVICE &&
                    (change.before.json[titleKey] != change.now.json[titleKey] || change.before.json[bodyKey] != change.now.json[bodyKey])
                ) {
                    timeline(
                        incident,
                        TimelineEntry(
                            at = t, type = "TEXT_CHANGED", rawId = change.now.rawId, part = change.part.key,
                            text = SourceText(title = change.now.json[titleKey].text(), body = change.now.json[bodyKey].text(), headRawId = change.now.rawId),
                        ),
                    )
                }
                if (incident.id !in withEvent) {
                    val fields = ArrayList<String>()
                    changedFields(change.before.json, change.now.json, "", fields)
                    if (fields.isNotEmpty()) {
                        timeline(incident, TimelineEntry(at = t, type = "SILENT_CHANGE", rawId = change.now.rawId, part = change.part.key, facets = fields))
                    }
                }
            }
        }

        /** Step 9: the events of the incidents, in the fixed order. */
        private fun emit(pending: MutableList<Pending>) {
            pending.sortWith(Events.ORDER)
            for (p in pending) {
                val incident = p.inc
                val audience = Events.audience(p.type, incident.category, incident.scope, incident.longRunning)
                val end = incident.end
                val isCatchUp = when (p.type) {
                    FeedType.ENDED -> end != null && (end.firstAbsent ?: end.confirmedAt) - end.lastSeen > rules.catchUpGapMs
                    FeedType.NEW, FeedType.REOPENED, FeedType.MISSED -> catchUp
                    else -> false
                }
                var wouldNotify = false
                when (p.type) {
                    FeedType.NEW, FeedType.REOPENED -> {
                        wouldNotify = Events.wouldNotifyNew(incident.category, audience, isCatchUp, incident.severity)
                        if (wouldNotify) incident.announced = true
                    }
                    FeedType.UPDATED -> wouldNotify = Events.wouldNotifyUpdate(incident.announced, p.facets, p.from, p.to)
                    FeedType.ENDED -> {
                        wouldNotify = incident.announced
                        incident.announced = false
                    }
                    else -> Unit
                }
                val detail = when (p.type) {
                    FeedType.NEW -> Events.obj(
                        "lagMs" to Events.num(incident.sourceCreated?.let { t - it }),
                        "pollGapMs" to Events.num(prevOk?.let { t - it }),
                    )
                    FeedType.UPDATED -> Events.obj(
                        "facets" to Events.strings(p.facets),
                        "from" to Events.facetValues(p.facets, p.from),
                        "to" to Events.facetValues(p.facets, p.to),
                    )
                    FeedType.ENDED -> Events.obj(
                        "evidence" to Events.str(end?.evidence?.name),
                        "endedBetween" to Events.strings(
                            listOfNotNull(end?.lastSeen, end?.let { it.firstAbsent ?: it.confirmedAt }).map { SourceTime.iso(it, zone) },
                        ),
                        "statedEnd" to Events.str(end?.statedEnd?.let { SourceTime.iso(it, zone) }),
                    )
                    FeedType.MISSED -> Events.obj("statedEnd" to Events.str(end?.statedEnd?.let { SourceTime.iso(it, zone) }))
                    else -> JsonObject(emptyMap())
                }
                events += FeedEvent(
                    id = state.nextEventId++, at = t, pollId = pollId, type = p.type, source = source, incidentId = incident.id,
                    kind = incident.kind, category = incident.category, severity = incident.severity, audience = audience,
                    catchUp = isCatchUp, wouldNotify = wouldNotify, notifiedAt = null, title = incident.title,
                    lines = incident.lines.map { it.name }, detail = detail,
                )
                timeline(incident, TimelineEntry(at = t, type = "EVENT:" + p.type.name, facets = p.facets.takeIf { it.isNotEmpty() }))
            }
        }
    }

    private companion object {
        /** Placeholder of a part between its creation and its first description. */
        val NO_FACTS = PartFacts(
            category = Category.DISRUPTION,
            effect = Effect.UNKNOWN_EFFECT, effectRule = null, effectRow = 0,
            severity = Severity.INFO,
            cause = Cause.UNKNOWN_CAUSE,
            headRawId = "",
        )

        /** Names of the fields that differ, nested objects as dotted paths, sorted. */
        fun changedFields(a: JsonObject, b: JsonObject, prefix: String, out: MutableList<String>) {
            for (key in (a.keys + b.keys).toSortedSet()) {
                val x = a[key]
                val y = b[key]
                if (x is JsonObject && y is JsonObject) {
                    changedFields(x, y, "$prefix$key.", out)
                } else if (x != y) {
                    out += prefix + key
                }
            }
        }
    }
}
