package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.core.engine.Facets
import io.github.memes4phil.oeffispotti.core.model.Category
import io.github.memes4phil.oeffispotti.core.model.Cause
import io.github.memes4phil.oeffispotti.core.model.Effect
import io.github.memes4phil.oeffispotti.core.model.EndEvidence
import io.github.memes4phil.oeffispotti.core.model.ExpectedEnd
import io.github.memes4phil.oeffispotti.core.model.ExpectedEndKind
import io.github.memes4phil.oeffispotti.core.model.FeedType
import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.Operator
import io.github.memes4phil.oeffispotti.core.model.Precision
import io.github.memes4phil.oeffispotti.core.model.Severity
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.model.Status
import java.time.ZoneId

/**
 * The words around the source texts. Pure: each function returns a [UiText] that the screens resolve, so the
 * German and English wording is tested against both string files. Source texts are never translated.
 */
object Labels {
    // ---------- times of an incident ----------

    /** "seit 16:51" for a running incident, "ab 18:00" for one that has not started; null without a stated start. */
    fun since(since: Long?, status: Status, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText? {
        since ?: return null
        val at = TimeFmt.moment(since, now, lang, zone = zone)
        return UiText.res(if (status == Status.PLANNED && since > now) R.string.label_from else R.string.label_since, at)
    }

    /**
     * What a row says about the end, decision 12.7: "bis ca. 17:15" only for an estimate the source stated,
     * "Ende nicht absehbar" only when the source says so, "Anzeige bis 23:30" when there is no estimate but the
     * platform text has an end time. ÖBB period ends are shown as stated, with their origin. Null: nothing known.
     */
    fun expectedEnd(end: ExpectedEnd, displayUntil: Long?, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText? {
        val at = end.at
        return when {
            end.kind == ExpectedEndKind.NOT_FORESEEABLE -> UiText.res(R.string.label_not_foreseeable)
            end.kind == ExpectedEndKind.AT && at != null -> {
                val text = when (end.precision) {
                    Precision.YEAR -> TimeFmt.day(at, zone).year.toString()
                    Precision.DAY -> TimeFmt.date(at, lang, withYear = true, zone = zone)
                    else -> TimeFmt.moment(at, now, lang, zone = zone)
                }
                val id = if (end.from?.startsWith("field:eDate") == true) R.string.label_period_until else R.string.label_until_about
                UiText.res(id, text)
            }
            displayUntil != null -> displayUntil(displayUntil, now, lang, zone)
            else -> null
        }
    }

    /** Like [expectedEnd], but says "Ende unbekannt" instead of nothing. */
    fun expectedEndOrUnknown(end: ExpectedEnd, displayUntil: Long?, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText =
        expectedEnd(end, displayUntil, now, lang, zone) ?: UiText.res(R.string.label_end_unknown)

    /** "Anzeige bis 23:30": a fact about the platform display, not an estimate. */
    fun displayUntil(at: Long, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText =
        UiText.res(R.string.label_display_until, TimeFmt.moment(at, now, lang, zone = zone))

    /** "beendet zwischen 22:04 und 22:05": nobody saw the end, only the last answer with it and the first without. */
    fun endedBetween(between: Pair<Long, Long>, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText {
        val (a, b) = TimeFmt.span(between.first, between.second, now, lang, zone)
        return UiText.res(R.string.label_ended_between, a, b)
    }

    /** "zwischen 16:57 und 21:23": a catch-up entry, the exact time is unknown. */
    fun between(between: Pair<Long, Long>, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText {
        val (a, b) = TimeFmt.span(between.first, between.second, now, lang, zone)
        return UiText.res(R.string.label_between, a, b)
    }

    /** "Während du weg warst, 16:57 bis 21:23": the header over the catch-up entries of one poll. */
    fun catchUpHeader(from: Long, to: Long, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText {
        val (a, b) = TimeFmt.span(from, to, now, lang, zone)
        return UiText.res(R.string.label_catch_up_header, a, b)
    }

    /** "Heute", "Gestern", or "Fr 11.12.". */
    fun dayHeader(ms: Long, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText {
        val d = TimeFmt.day(ms, zone)
        val today = TimeFmt.day(now, zone)
        return when (d) {
            today -> UiText.res(R.string.label_today)
            today.minusDays(1) -> UiText.res(R.string.label_yesterday)
            else -> UiText.res(
                R.string.label_day_date,
                UiText.res(WEEKDAYS[d.dayOfWeek.value - 1]),
                TimeFmt.date(ms, lang, withYear = d.year != today.year, zone = zone),
            )
        }
    }

    private val WEEKDAYS = intArrayOf(R.string.day_1, R.string.day_2, R.string.day_3, R.string.day_4, R.string.day_5, R.string.day_6, R.string.day_7)

    // ---------- names ----------

    /** A size on disk: "840 kB" below one megabyte, else "1,2 MB" / "1.2 MB" with one decimal. */
    fun size(bytes: Long, lang: Lang): UiText {
        val kb = (bytes + 1023) / 1024
        if (kb < 1024) return UiText.res(R.string.unit_kb, kb.toString())
        val tenths = (bytes * 10 + MB / 2) / MB
        val text = "${tenths / 10}${if (lang == Lang.DE) "," else "."}${tenths % 10}"
        return UiText.res(R.string.unit_mb, text)
    }

    private const val MB = 1024L * 1024L

    fun source(id: SourceId): UiText = UiText.res(if (id == SourceId.WL) R.string.source_wl else R.string.source_oebb)

    fun operator(op: Operator): UiText = UiText.res(if (op == Operator.WL) R.string.source_wl else R.string.source_oebb)

    /** "ÖBB", "Wiener Linien und ÖBB". */
    fun sources(ids: List<SourceId>): UiText = when (ids.size) {
        0 -> UiText.raw("")
        1 -> source(ids[0])
        else -> UiText.res(R.string.label_and, source(ids[0]), source(ids[1]))
    }

    fun severity(s: Severity): UiText = UiText.res(
        when (s) {
            Severity.SEVERE -> R.string.severity_severe
            Severity.WARNING -> R.string.severity_warning
            Severity.INFO -> R.string.severity_info
        },
    )

    fun status(s: Status): UiText = UiText.res(
        when (s) {
            Status.ACTIVE -> R.string.state_active
            Status.PLANNED -> R.string.state_planned
            Status.RESOLVED -> R.string.state_resolved
            Status.SUSPECTED -> R.string.state_suspected
        },
    )

    fun kind(k: Kind): UiText = UiText.res(
        when (k) {
            Kind.LINE -> R.string.kind_line
            Kind.STOP -> R.string.kind_stop
            Kind.RAIL -> R.string.kind_rail
            Kind.LIFT -> R.string.kind_lift
            Kind.ESCALATOR -> R.string.kind_escalator
        },
    )

    fun category(c: Category): UiText = UiText.res(
        when (c) {
            Category.DISRUPTION -> R.string.category_disruption
            Category.WORKS -> R.string.category_works
            Category.FACILITY -> R.string.category_facility
        },
    )

    /** The effect as the user interface names it: by the rule of the effect table that decided (section 5.1). */
    fun effectRule(rule: String?, effect: Effect): UiText = when (rule) {
        "nachwirkung" -> UiText.res(R.string.rule_nachwirkung)
        "kein_betrieb" -> UiText.res(R.string.rule_kein_betrieb)
        "umleitung" -> UiText.res(R.string.rule_umleitung)
        "kurzfuehrung" -> UiText.res(R.string.rule_kurzfuehrung)
        "kein_halt" -> UiText.res(R.string.rule_kein_halt)
        "fahrtbehinderung" -> UiText.res(R.string.rule_fahrtbehinderung)
        "unregelmaessig" -> UiText.res(R.string.rule_unregelmaessig)
        "halt_verlegt" -> UiText.res(R.string.rule_halt_verlegt)
        "fahrplan" -> UiText.res(R.string.rule_fahrplan)
        "facility" -> UiText.res(R.string.rule_facility)
        else -> effect(effect)
    }

    fun effect(e: Effect): UiText = UiText.res(
        when (e) {
            Effect.NO_SERVICE -> R.string.effect_no_service
            Effect.REDUCED_SERVICE -> R.string.effect_reduced_service
            Effect.SIGNIFICANT_DELAYS -> R.string.effect_significant_delays
            Effect.DETOUR -> R.string.effect_detour
            Effect.ADDITIONAL_SERVICE -> R.string.effect_additional_service
            Effect.MODIFIED_SERVICE -> R.string.effect_modified_service
            Effect.OTHER_EFFECT -> R.string.effect_other
            Effect.UNKNOWN_EFFECT -> R.string.effect_unknown
            Effect.STOP_MOVED -> R.string.effect_stop_moved
            Effect.NO_EFFECT -> R.string.effect_none
            Effect.ACCESSIBILITY_ISSUE -> R.string.effect_accessibility
        },
    )

    fun cause(c: Cause): UiText = UiText.res(
        when (c) {
            Cause.UNKNOWN_CAUSE -> R.string.cause_unknown
            Cause.OTHER_CAUSE -> R.string.cause_other
            Cause.TECHNICAL_PROBLEM -> R.string.cause_technical
            Cause.STRIKE -> R.string.cause_strike
            Cause.DEMONSTRATION -> R.string.cause_demonstration
            Cause.ACCIDENT -> R.string.cause_accident
            Cause.HOLIDAY -> R.string.cause_holiday
            Cause.WEATHER -> R.string.cause_weather
            Cause.MAINTENANCE -> R.string.cause_maintenance
            Cause.CONSTRUCTION -> R.string.cause_construction
            Cause.POLICE_ACTIVITY -> R.string.cause_police
            Cause.MEDICAL_EMERGENCY -> R.string.cause_medical
        },
    )

    fun evidence(e: EndEvidence): UiText = UiText.res(
        when (e) {
            EndEvidence.SOURCE_STATUS -> R.string.evidence_source_status
            EndEvidence.ABSENT_AFTER_STATED_END -> R.string.evidence_after_stated_end
            EndEvidence.GAP_SUPERSEDED -> R.string.evidence_gap_superseded
            EndEvidence.ABSENT_2 -> R.string.evidence_absent_2
        },
    )

    /** The event chip: NEU, GEÄNDERT, BEENDET and so on. */
    fun feedType(t: FeedType): UiText = UiText.res(
        when (t) {
            FeedType.NEW -> R.string.feed_new
            FeedType.UPDATED -> R.string.feed_updated
            FeedType.ENDED -> R.string.feed_ended
            FeedType.REOPENED -> R.string.feed_reopened
            FeedType.STARTED -> R.string.feed_started
            FeedType.MISSED -> R.string.feed_missed
            FeedType.BASELINE -> R.string.feed_baseline
            FeedType.SOURCE_DOWN -> R.string.feed_source_down
            FeedType.SOURCE_BACK -> R.string.feed_source_back
        },
    )

    /** A facet name of an UPDATED event; unknown names are shown as they are. */
    fun facet(name: String): UiText = when (name) {
        Facets.TEXT -> UiText.res(R.string.facet_text)
        Facets.SEVERITY -> UiText.res(R.string.facet_severity)
        Facets.EFFECT -> UiText.res(R.string.facet_effect)
        Facets.EXPECTED_END -> UiText.res(R.string.facet_expected_end)
        Facets.LINES -> UiText.res(R.string.facet_lines)
        Facets.FOLLOW_UP -> UiText.res(R.string.facet_follow_up)
        Facets.CATEGORY -> UiText.res(R.string.facet_category)
        Facets.PERIOD -> UiText.res(R.string.facet_period)
        Facets.SCOPE -> UiText.res(R.string.facet_scope)
        else -> UiText.raw(name)
    }

    /** "Geändert: Schwere, erwartetes Ende". */
    fun changed(facets: List<String>): UiText = UiText.res(R.string.feed_changed, UiText.Joined(facets.map { facet(it) }, ", "))

    /**
     * The value of a facet in an UPDATED event, readable: severity and effect names, the expected end
     * ("UNKNOWN", "NOT_FORESEEABLE" or "AT:<minutes since the epoch>"), line names ("18,O" as "18, O") and the
     * follow-up number; no lines and follow-up 0 read "keine" / "none". Null for facets whose value is a hash or a
     * raw field list.
     */
    fun facetValue(name: String, value: String?, now: Long, lang: Lang, zone: ZoneId = TimeFmt.VIENNA): UiText? {
        value ?: return null
        return when (name) {
            Facets.SEVERITY -> Severity.entries.firstOrNull { it.name == value }?.let { severity(it) }
            Facets.EFFECT -> Effect.entries.firstOrNull { it.name == value }?.let { effect(it) }
            Facets.CATEGORY -> Category.entries.firstOrNull { it.name == value }?.let { category(it) }
            Facets.EXPECTED_END -> when {
                value == ExpectedEndKind.UNKNOWN.name -> UiText.res(R.string.label_end_unknown)
                value == ExpectedEndKind.NOT_FORESEEABLE.name -> UiText.res(R.string.label_not_foreseeable)
                else -> Facets.expectedEndInstant(value)?.let { UiText.raw(TimeFmt.moment(it, now, lang, zone = zone)) }
            }
            Facets.LINES -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                .takeIf { it.isNotEmpty() }?.let { UiText.raw(it.joinToString(", ")) } ?: UiText.res(R.string.facet_none)
            Facets.FOLLOW_UP -> if (value.trim() == "0") UiText.res(R.string.facet_none) else UiText.raw(value)
            else -> null
        }
    }

    /** A raw category token of a source answer, as named on screen; unknown tokens stay as they are. */
    fun rawCategory(token: String): UiText = when (token) {
        "stoerunglang" -> UiText.res(R.string.rawcat_stoerunglang)
        "stoerungkurz" -> UiText.res(R.string.rawcat_stoerungkurz)
        "aufzugsinfo" -> UiText.res(R.string.rawcat_aufzugsinfo)
        "fahrtreppeninfo" -> UiText.res(R.string.rawcat_fahrtreppeninfo)
        "him" -> UiText.res(R.string.rawcat_him)
        "cap" -> UiText.res(R.string.rawcat_cap)
        else -> UiText.raw(token)
    }

    /** A poll outcome token (OK, PARTIAL, REFUSED, NO_ANSWER, NONE). */
    fun outcome(token: String): UiText = when (token) {
        "OK" -> UiText.res(R.string.outcome_ok)
        "PARTIAL" -> UiText.res(R.string.outcome_partial)
        "REFUSED" -> UiText.res(R.string.outcome_refused)
        "NO_ANSWER" -> UiText.res(R.string.outcome_no_answer)
        else -> UiText.res(R.string.outcome_none)
    }
}
