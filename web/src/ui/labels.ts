// The words around the source texts, port of the app's Labels.kt (with a Lang instead of resources), the state
// words of Freshness.kt, and the site's own freshness states (website.md 5.8). Source texts are never translated.
import type {
  Category, Cause, Effect, EndEvidence, ExpectedEnd, FeedType, Iso, Kind, Lang, Operator, Severity, SourceKey,
  SourceView, Status,
} from '../contract';
import { appString } from '../i18n/strings';
import { kit } from '../i18n/kit';
import { ago, date, dayKey, dayKeyPlus, moment, parseIso, span, viennaParts } from './time';

const msOf = (v: Iso | number | null | undefined): number | null => (typeof v === 'number' ? v : parseIso(v));

// ---------- times of an incident ----------

/** "seit 16:51" for a running incident, "ab 18:00" for one that has not started; null without a stated start. */
export function since(since: Iso | number | null, status: Status, now: number, lang: Lang): string | null {
  const at = msOf(since);
  if (at == null) return null;
  return appString(lang, status === 'PLANNED' && at > now ? 'label_from' : 'label_since', moment(at, now, lang));
}

/**
 * What a row says about the end: "bis ca. 17:15" only for an estimate the source stated, "Ende nicht absehbar"
 * only when the source says so, "Anzeige bis 23:30" when there is no estimate but the platform text has an end
 * time. ÖBB period ends are shown as stated, with their origin. Null: nothing known.
 */
export function expectedEnd(end: ExpectedEnd, displayUntilAt: Iso | null, now: number, lang: Lang): string | null {
  const at = msOf(end.at);
  if (end.kind === 'NOT_FORESEEABLE') return appString(lang, 'label_not_foreseeable');
  if (end.kind === 'AT' && at != null) {
    const text = end.precision === 'YEAR' ? String(viennaParts(at).y)
      : end.precision === 'DAY' ? date(at, lang, true)
        : moment(at, now, lang);
    return appString(lang, end.from?.startsWith('field:eDate') ? 'label_period_until' : 'label_until_about', text);
  }
  const until = msOf(displayUntilAt);
  return until != null ? displayUntil(until, now, lang) : null;
}

/** Like [expectedEnd], but says "Ende unbekannt" instead of nothing. */
export function expectedEndOrUnknown(end: ExpectedEnd, displayUntilAt: Iso | null, now: number, lang: Lang): string {
  return expectedEnd(end, displayUntilAt, now, lang) ?? appString(lang, 'label_end_unknown');
}

/** "Anzeige bis 23:30": a fact about the platform display, not an estimate. */
export function displayUntil(at: number, now: number, lang: Lang): string {
  return appString(lang, 'label_display_until', moment(at, now, lang));
}

/** "beendet zwischen 22:04 und 22:05": nobody saw the end, only the last answer with it and the first without. */
export function endedBetween(between: readonly [number, number], now: number, lang: Lang): string {
  const [a, b] = span(between[0], between[1], now, lang);
  return appString(lang, 'label_ended_between', a, b);
}

/** "zwischen 16:57 und 21:23": a catch-up entry, the exact time is unknown. */
export function between(between: readonly [number, number], now: number, lang: Lang): string {
  const [a, b] = span(between[0], between[1], now, lang);
  return appString(lang, 'label_between', a, b);
}

/**
 * The header over the catch-up entries of one poll: "Während du weg warst, 16:57 bis 21:23" for this browser's ÖBB
 * polls, "Lücke im Snapshot-Job, 14:05 bis 14:41" for the Wiener Linien snapshot.
 */
export function catchUpHeader(from: number, to: number, now: number, lang: Lang, via: 'snapshot' | 'browser'): string {
  const [a, b] = span(from, to, now, lang);
  return via === 'browser' ? appString(lang, 'label_catch_up_header', a, b) : kit(lang, 'catchUp.snapshot', a, b);
}

/** "Heute", "Gestern", or "Fr 11.12." (with the year when it is not the current one). */
export function dayHeader(ms: number, now: number, lang: Lang): string {
  const d = dayKey(ms);
  if (d === dayKey(now)) return appString(lang, 'label_today');
  if (d === dayKeyPlus(now, -1)) return appString(lang, 'label_yesterday');
  const p = viennaParts(ms);
  return appString(lang, 'label_day_date', appString(lang, `day_${p.weekday}`), date(ms, lang, p.y !== viennaParts(now).y));
}

// ---------- names ----------

const MB = 1024 * 1024;

/** A size: "840 kB" below one megabyte, else "1,2 MB" / "1.2 MB" with one decimal. */
export function size(bytes: number, lang: Lang): string {
  const kb = Math.floor((bytes + 1023) / 1024);
  if (kb < 1024) return appString(lang, 'unit_kb', String(kb));
  const tenths = Math.floor((bytes * 10 + MB / 2) / MB);
  return appString(lang, 'unit_mb', `${Math.floor(tenths / 10)}${lang === 'de' ? ',' : '.'}${tenths % 10}`);
}

export function source(s: SourceKey, lang: Lang): string {
  return appString(lang, s === 'wl' ? 'source_wl' : 'source_oebb');
}

export function operator(o: Operator, lang: Lang): string {
  return appString(lang, o === 'WL' ? 'source_wl' : 'source_oebb');
}

/** "ÖBB", "Wiener Linien und ÖBB". */
export function sources(list: readonly SourceKey[], lang: Lang): string {
  if (list.length === 0) return '';
  if (list.length === 1) return source(list[0]!, lang);
  return appString(lang, 'label_and', source(list[0]!, lang), source(list[1]!, lang));
}

const SEVERITY: Record<Severity, string> = { SEVERE: 'severity_severe', WARNING: 'severity_warning', INFO: 'severity_info' };
const STATUS: Record<Status, string> = {
  ACTIVE: 'state_active', PLANNED: 'state_planned', RESOLVED: 'state_resolved', SUSPECTED: 'state_suspected',
};
const KIND: Record<Kind, string> = {
  LINE: 'kind_line', STOP: 'kind_stop', RAIL: 'kind_rail', LIFT: 'kind_lift', ESCALATOR: 'kind_escalator',
};
const CATEGORY: Record<Category, string> = {
  DISRUPTION: 'category_disruption', WORKS: 'category_works', FACILITY: 'category_facility',
};
const RULES: Readonly<Record<string, string>> = {
  nachwirkung: 'rule_nachwirkung',
  kein_betrieb: 'rule_kein_betrieb',
  umleitung: 'rule_umleitung',
  kurzfuehrung: 'rule_kurzfuehrung',
  kein_halt: 'rule_kein_halt',
  fahrtbehinderung: 'rule_fahrtbehinderung',
  unregelmaessig: 'rule_unregelmaessig',
  halt_verlegt: 'rule_halt_verlegt',
  fahrplan: 'rule_fahrplan',
  facility: 'rule_facility',
};
const EFFECT: Record<Effect, string> = {
  NO_SERVICE: 'effect_no_service',
  REDUCED_SERVICE: 'effect_reduced_service',
  SIGNIFICANT_DELAYS: 'effect_significant_delays',
  DETOUR: 'effect_detour',
  ADDITIONAL_SERVICE: 'effect_additional_service',
  MODIFIED_SERVICE: 'effect_modified_service',
  OTHER_EFFECT: 'effect_other',
  UNKNOWN_EFFECT: 'effect_unknown',
  STOP_MOVED: 'effect_stop_moved',
  NO_EFFECT: 'effect_none',
  ACCESSIBILITY_ISSUE: 'effect_accessibility',
};
const CAUSE: Record<Cause, string> = {
  UNKNOWN_CAUSE: 'cause_unknown',
  OTHER_CAUSE: 'cause_other',
  TECHNICAL_PROBLEM: 'cause_technical',
  STRIKE: 'cause_strike',
  DEMONSTRATION: 'cause_demonstration',
  ACCIDENT: 'cause_accident',
  HOLIDAY: 'cause_holiday',
  WEATHER: 'cause_weather',
  MAINTENANCE: 'cause_maintenance',
  CONSTRUCTION: 'cause_construction',
  POLICE_ACTIVITY: 'cause_police',
  MEDICAL_EMERGENCY: 'cause_medical',
};
const EVIDENCE: Record<EndEvidence, string> = {
  SOURCE_STATUS: 'evidence_source_status',
  ABSENT_AFTER_STATED_END: 'evidence_after_stated_end',
  GAP_SUPERSEDED: 'evidence_gap_superseded',
  ABSENT_2: 'evidence_absent_2',
};
const FEED_TYPE: Record<FeedType, string> = {
  NEW: 'feed_new',
  UPDATED: 'feed_updated',
  ENDED: 'feed_ended',
  REOPENED: 'feed_reopened',
  STARTED: 'feed_started',
  MISSED: 'feed_missed',
  BASELINE: 'feed_baseline',
  SOURCE_DOWN: 'feed_source_down',
  SOURCE_BACK: 'feed_source_back',
};
const FACETS: Readonly<Record<string, string>> = {
  TEXT: 'facet_text',
  SEVERITY: 'facet_severity',
  EFFECT: 'facet_effect',
  EXPECTED_END: 'facet_expected_end',
  LINES: 'facet_lines',
  FOLLOW_UP: 'facet_follow_up',
  CATEGORY: 'facet_category',
  PERIOD: 'facet_period',
  SCOPE: 'facet_scope',
};
const RAW_CATEGORY: Readonly<Record<string, string>> = {
  stoerunglang: 'rawcat_stoerunglang',
  stoerungkurz: 'rawcat_stoerungkurz',
  aufzugsinfo: 'rawcat_aufzugsinfo',
  fahrtreppeninfo: 'rawcat_fahrtreppeninfo',
  him: 'rawcat_him',
  cap: 'rawcat_cap',
};
const OUTCOME: Readonly<Record<string, string>> = {
  OK: 'outcome_ok', PARTIAL: 'outcome_partial', REFUSED: 'outcome_refused', NO_ANSWER: 'outcome_no_answer',
};

export const severity = (s: Severity, lang: Lang): string => appString(lang, SEVERITY[s]);
export const status = (s: Status, lang: Lang): string => appString(lang, STATUS[s]);
export const kind = (k: Kind, lang: Lang): string => appString(lang, KIND[k]);
export const category = (c: Category, lang: Lang): string => appString(lang, CATEGORY[c]);
export const effect = (e: Effect, lang: Lang): string => appString(lang, EFFECT[e]);
export const cause = (c: Cause, lang: Lang): string => appString(lang, CAUSE[c]);
export const evidence = (e: EndEvidence, lang: Lang): string => appString(lang, EVIDENCE[e]);

/** The effect as the user interface names it: by the rule of the effect table that decided. */
export function effectRule(rule: string | null, eff: Effect, lang: Lang): string {
  const id = rule != null && Object.hasOwn(RULES, rule) ? RULES[rule] : undefined;
  return id ? appString(lang, id) : effect(eff, lang);
}

/** The event chip: NEU, GEÄNDERT, BEENDET and so on. */
export function feedType(t: FeedType, lang: Lang): string {
  return appString(lang, FEED_TYPE[t]);
}

/** A facet name of an UPDATED event; unknown names are shown as they are. */
export function facet(name: string, lang: Lang): string {
  return Object.hasOwn(FACETS, name) ? appString(lang, FACETS[name]!) : name;
}

/** "Geändert: Schwere, erwartetes Ende". */
export function changed(facets: readonly string[], lang: Lang): string {
  return appString(lang, 'feed_changed', facets.map((f) => facet(f, lang)).join(', '));
}

/**
 * The value of a facet in an UPDATED event, readable: severity, effect and category names, the expected end
 * ("UNKNOWN", "NOT_FORESEEABLE" or "AT:<minutes since the epoch>"), line names ("18,O" as "18, O") and the
 * follow-up number; no lines and follow-up 0 read "keine" / "none". Null for facets whose value is a hash or a
 * raw field list.
 */
export function facetValue(name: string, value: string | number | null, now: number, lang: Lang): string | null {
  if (value == null) return null;
  const v = String(value);
  switch (name) {
    case 'SEVERITY': return Object.hasOwn(SEVERITY, v) ? severity(v as Severity, lang) : null;
    case 'EFFECT': return Object.hasOwn(EFFECT, v) ? effect(v as Effect, lang) : null;
    case 'CATEGORY': return Object.hasOwn(CATEGORY, v) ? category(v as Category, lang) : null;
    case 'EXPECTED_END': {
      if (v === 'UNKNOWN') return appString(lang, 'label_end_unknown');
      if (v === 'NOT_FORESEEABLE') return appString(lang, 'label_not_foreseeable');
      // "AT:<whole minutes since the epoch>"; anything else carries no instant.
      const i = v.indexOf(':');
      const minutes = i < 0 ? '' : v.slice(i + 1);
      return /^[-+]?[0-9]+$/.test(minutes) ? moment(Number(minutes) * 60_000, now, lang) : null;
    }
    case 'LINES': {
      const names = v.split(',').map((s) => s.trim()).filter((s) => s.length > 0);
      return names.length ? names.join(', ') : appString(lang, 'facet_none');
    }
    case 'FOLLOW_UP': return v.trim() === '0' ? appString(lang, 'facet_none') : v;
    default: return null;
  }
}

/** A raw category token of a source answer, as named on screen; unknown tokens stay as they are. */
export function rawCategory(token: string, lang: Lang): string {
  return Object.hasOwn(RAW_CATEGORY, token) ? appString(lang, RAW_CATEGORY[token]!) : token;
}

/** A poll outcome token (OK, PARTIAL, REFUSED, NO_ANSWER; anything else reads "none yet"). */
export function outcome(token: string, lang: Lang): string {
  return appString(lang, Object.hasOwn(OUTCOME, token) ? OUTCOME[token]! : 'outcome_none');
}

// ---------- freshness (5.8): area C computes, these functions word it ----------

/** True while the Wiener Linien window has neither loaded nor failed: "Snapshot wird geladen …". */
function loading(view: SourceView): boolean {
  return view.via === 'snapshot' && (view.snapshot == null || (view.snapshot.loadedAt == null && view.snapshot.loadError == null));
}

/** The state word of a source: "aktuell", "verzögert", "abgelehnt (mc_316)", "Snapshot-Job gestoppt" … */
export function freshnessState(view: SourceView, lang: Lang): string {
  switch (view.freshness) {
    case 'FRESH': return appString(lang, 'health_fresh');
    case 'DELAYED': return kit(lang, 'state.delayed');
    case 'STALE': return appString(lang, 'health_stale');
    case 'PARTIAL': return appString(lang, 'health_partial', view.partial.map((c) => rawCategory(c, lang)).join(', '));
    case 'REFUSED': return appString(lang, 'health_refused', view.why || '?');
    case 'NO_ANSWER': return view.why ? kit(lang, 'state.noAnswerWhy', view.why) : appString(lang, 'health_no_answer');
    case 'NO_DATA_YET': return loading(view) ? kit(lang, 'state.loading') : appString(lang, 'health_no_data_yet');
    case 'JOB_STOPPED': return kit(lang, 'state.jobStopped');
    case 'LOAD_FAILED': return view.why?.startsWith('schema_') ? kit(lang, 'state.schema') : kit(lang, 'state.loadFailed', view.why || '?');
    case 'BLOCKED': return kit(lang, 'state.blocked');
    case 'OFF': return kit(lang, 'state.off');
  }
}

/**
 * The compact line of a source. Wiener Linien (through the snapshot): the time of the newest good recorded poll
 * and its age, after the state word unless FRESH: "Stand 14:05 · vor 7 min", "verzögert · Stand 13:31 · vor 34 min",
 * plus "offline" when the window came from the browser cache. ÖBB (this browser): the app's line,
 * "aktuell · 14:12:40" or "keine Antwort · zuletzt Daten 14:10:02".
 */
export function freshnessLine(view: SourceView, now: number, lang: Lang): string {
  const state = freshnessState(view, lang);
  const f = view.freshness;
  if (f === 'NO_DATA_YET' || f === 'OFF') return state;
  const lastOk = view.lastOkAt != null && view.lastOkAt > 0 ? view.lastOkAt : null;
  if (view.via === 'snapshot') {
    const parts: string[] = [];
    if (f !== 'FRESH') parts.push(state);
    if (lastOk != null) parts.push(appString(lang, 'board_as_of', moment(lastOk, now, lang)), ago(lastOk, now, lang));
    else parts.push(appString(lang, 'health_never_ok'));
    if (view.snapshot?.fromCache) parts.push(kit(lang, 'state.offline'));
    return parts.join(' · ');
  }
  const time = lastOk != null ? moment(lastOk, now, lang, true) : null;
  if (f === 'FRESH' && time != null) return `${state} · ${time}`;
  if (time != null) return `${state} · ${appString(lang, 'health_last_ok', time)}`;
  return `${state} · ${appString(lang, 'health_never_ok')}`;
}

/** "ÖBB: nächste Anfrage um 14:13:05": a refresh never goes sooner than the gates allow. */
export function refreshWait(s: SourceKey, at: number, now: number, lang: Lang): string {
  return appString(lang, 'refresh_wait', source(s, lang), moment(at, now, lang, true));
}
