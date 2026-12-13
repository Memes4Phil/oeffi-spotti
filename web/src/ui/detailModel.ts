// The words of the incident detail that come from the incident's own fields: port of the app's DetailModel.kt
// (timeline, timing, sources), with the site's notes on where "first seen" comes from (website.md 5.5). Pure.
import type { EndEvidence, FeedEventJson, FeedType, IncidentJson, Lang, SourceText } from '../contract';
import { appPlural, appString } from '../i18n/strings';
import { detailWords } from '../i18n/site-detail';
import * as labels from './labels';
import { duration, moment, parseIso, span } from './time';

/**
 * One line of the timeline: a title in words, a note below it (for an update the old and new values, one facet
 * per line), and the source's own text where the entry carries one.
 */
export interface TimelineLine { at: number; time: string; title: string; note: string | null; text: SourceText | null; eventType: FeedType | null }
/** One row of the "Zeiten / Timing" block: a timestamp or a lag; [value] null shows "–". */
export interface TimingLine { label: string; value: string | null; note: string | null }
/** One row of the sources: a raw item id and what it is; or the operator. */
export interface SourceLine { label: string; value: string }

// The timeline entry types the engine writes (incidents.md section 1).
export const FIRST_SEEN = 'FIRST_SEEN';
export const ROOT = 'ROOT';
export const FOLLOW_UP = 'FOLLOW_UP';
export const PART_JOINED = 'PART_JOINED';
export const PART_ENDED = 'PART_ENDED';
export const PART_BACK = 'PART_BACK';
export const TEXT_CHANGED = 'TEXT_CHANGED';
export const SILENT_CHANGE = 'SILENT_CHANGE';
export const EVENT = 'EVENT:';

const FEED_TYPES: readonly FeedType[] = ['NEW', 'UPDATED', 'ENDED', 'REOPENED', 'STARTED', 'MISSED', 'BASELINE', 'SOURCE_DOWN', 'SOURCE_BACK'];
const EVIDENCES: readonly EndEvidence[] = ['SOURCE_STATUS', 'ABSENT_AFTER_STATED_END', 'GAP_SUPERSEDED', 'ABSENT_2'];

/** A timeline entry as the golden JSON writes it. */
type Entry = IncidentJson['timeline'][number];

/** The feed event type of an "EVENT:<type>" entry; null for every other entry and for an unknown type. */
export function eventType(type: string): FeedType | null {
  if (!type.startsWith(EVENT)) return null;
  const t = type.slice(EVENT.length);
  return FEED_TYPES.find((x) => x === t) ?? null;
}

/**
 * The title of a timeline entry, always in words of the string files and never a type token. An update reads like
 * its feed row ("Geändert: Text, Folgemeldung"); an entry of a type this version does not know is "Sonstiger Eintrag".
 */
export function title(e: Pick<Entry, 'type' | 'n' | 'facets'>, lang: Lang): string {
  switch (e.type) {
    case FIRST_SEEN: return appString(lang, 'tl_first_seen');
    case ROOT: return appString(lang, 'tl_root');
    case FOLLOW_UP: return appString(lang, 'tl_follow_up', e.n ?? 0);
    case PART_JOINED: return appString(lang, 'tl_part_joined');
    case PART_ENDED: return appString(lang, 'tl_part_ended');
    case PART_BACK: return appString(lang, 'tl_part_back');
    case TEXT_CHANGED: return appString(lang, 'tl_text_changed');
    case SILENT_CHANGE: return appString(lang, 'tl_silent_change');
  }
  switch (eventType(e.type)) {
    case 'NEW': return appString(lang, 'tl_new');
    case 'UPDATED': return e.facets && e.facets.length ? labels.changed(e.facets, lang) : appString(lang, 'tl_updated');
    case 'ENDED': return appString(lang, 'tl_ended');
    case 'REOPENED': return appString(lang, 'tl_reopened');
    case 'STARTED': return appString(lang, 'tl_started');
    case 'MISSED': return appString(lang, 'tl_missed');
    // Baseline and source health have no incident; an unknown type is not shown by its token either.
    default: return appString(lang, 'tl_other');
  }
}

/** Source fields of a silent change that have a name on screen; every other field is a raw path and not shown. */
const SILENT_FIELDS: Readonly<Record<string, string>> = { 'attributes.reason': 'tl_field_reason' };

function silentFields(fields: readonly string[] | null, lang: Lang): string | null {
  const ids = [...new Set((fields ?? []).filter((f) => Object.hasOwn(SILENT_FIELDS, f)).map((f) => SILENT_FIELDS[f]!))];
  return ids.length ? ids.map((id) => appString(lang, id)).join(', ') : null;
}

function evidenceOf(name: unknown, lang: Lang): string | null {
  const e = EVIDENCES.find((x) => x === name);
  return e ? labels.evidence(e, lang) : null;
}

/** The event of [type] written at [at], the instant of the timeline entry. */
function eventAt(events: readonly FeedEventJson[], type: FeedType, at: number): FeedEventJson | null {
  return events.find((ev) => ev.type === type && parseIso(ev.at) === at) ?? null;
}

/** A scalar value of an update's from/to map; anything else (a list, an object) is not readable. */
function scalar(o: Record<string, string | number | null> | undefined, key: string): string | number | null {
  if (!o || !Object.hasOwn(o, key)) return null;
  const v = o[key];
  return typeof v === 'string' || typeof v === 'number' ? v : null;
}

/**
 * The old and new values of an update, one facet per line, with the feed's facet names: "Folgemeldung: keine → 1",
 * "erwartetes Ende: Ende unbekannt → 22:11". Facets whose value is a hash (the text) are named in the title only.
 */
function changes(facets: readonly string[], ev: FeedEventJson | null, now: number, lang: Lang): string | null {
  const from = ev?.detail.from;
  const to = ev?.detail.to;
  const parts: string[] = [];
  for (const f of facets) {
    const a = labels.facetValue(f, scalar(from, f), now, lang);
    const b = labels.facetValue(f, scalar(to, f), now, lang);
    if (a == null && b == null) continue;
    parts.push(appString(lang, 'tl_change', labels.facet(f, lang), a ?? '–', b ?? '–'));
  }
  return parts.length ? parts.join('\n') : null;
}

/** The line below the title: when the source created an item, why a part ended, what an update changed. */
function note(e: Entry, at: number, events: readonly FeedEventJson[], now: number, lang: Lang): string | null {
  switch (e.type) {
    case ROOT:
    case FOLLOW_UP: {
      const src = parseIso(e.sourceAt);
      return src == null ? null : appString(lang, 'tl_source_at', moment(src, now, lang));
    }
    case PART_ENDED: return evidenceOf(e.evidence, lang);
    case SILENT_CHANGE: return silentFields(e.facets, lang);
  }
  switch (eventType(e.type)) {
    case 'UPDATED': return e.facets ? changes(e.facets, eventAt(events, 'UPDATED', at), now, lang) : null;
    case 'ENDED': return evidenceOf(eventAt(events, 'ENDED', at)?.detail.evidence, lang);
    case 'MISSED': return appString(lang, 'feed_text_missed');
    default: return null;
  }
}

/** The source's text as the entry kept it; event entries carry none. */
function textOfEntry(e: Entry): SourceText | null {
  switch (e.type) {
    case ROOT:
    case FOLLOW_UP:
    case PART_JOINED:
    case TEXT_CHANGED: return e.text;
    case FIRST_SEEN:
    case PART_ENDED:
    case PART_BACK:
    case SILENT_CHANGE: return null;
    default: return e.type.startsWith(EVENT) ? null : e.text;
  }
}

/**
 * The timeline, oldest first (entries of one poll keep their order). [events]: the feed events of the incident;
 * an update and an end take their details from the matching one. ÖBB texts are turned into plain text.
 */
export function timeline(incident: IncidentJson, events: readonly FeedEventJson[], now: number, lang: Lang): TimelineLine[] {
  const entries = incident.timeline
    .map((e, i) => ({ e, i, at: parseIso(e.at) ?? 0 }))
    .sort((a, b) => a.at - b.at || a.i - b.i);
  return entries.map(({ e, at }) => {
    const raw = textOfEntry(e);
    const text = raw && incident.operator === 'OEBB'
      ? { ...raw, title: plainText(raw.title), body: plainText(raw.body) }
      : raw;
    return { at, time: moment(at, now, lang), title: title(e, lang), note: note(e, at, events, now, lang), text, eventType: eventType(e.type) };
  });
}

/**
 * The four timestamps and the lags between them. "Zuerst gesehen" says who saw it: the snapshot job (Wiener
 * Linien) or this browser (ÖBB). "Benachrichtigt" is "–": the website sends no notifications. Lags after a first
 * check or a gap say nothing about our speed and get a note.
 */
export function timing(incident: IncidentJson, via: 'snapshot' | 'browser', now: number, lang: Lang): TimingLine[] {
  const t = incident.times;
  const statedStart = parseIso(t.statedStart);
  const sourceCreated = parseIso(t.sourceCreated);
  const firstSeen = parseIso(t.firstSeen);
  const notified = parseIso(t.notified);
  const at = (ms: number | null): string | null => (ms == null ? null : moment(ms, now, lang, true));
  const lag = (a: number | null, b: number | null): string | null => (a != null && b != null ? duration(b - a, lang) : null);
  const d = incident.firstSeenDetail;
  const prev = parseIso(d.previousOkPoll);
  let seenNote: string | null = null;
  if (d.kind === 'BASELINE') {
    seenNote = detailWords(lang, via === 'snapshot' ? 'timing.baselineSnapshot' : 'timing.baselineBrowser');
  } else if (prev != null && firstSeen != null) {
    const [a, b] = span(prev, firstSeen, now, lang);
    seenNote = appString(lang, d.kind === 'CATCH_UP' ? 'timing_catchup_note' : 'timing_live_note', a, b);
  }
  const who = detailWords(lang, via === 'snapshot' ? 'timing.viaSnapshot' : 'timing.viaBrowser');
  return [
    { label: appString(lang, 'timing_stated_start'), value: at(statedStart), note: null },
    { label: appString(lang, 'timing_source_created'), value: at(sourceCreated), note: null },
    { label: detailWords(lang, 'timing.firstSeen'), value: at(firstSeen), note: seenNote ? `${who} ${seenNote}` : who },
    { label: appString(lang, 'timing_notified'), value: at(notified), note: notified == null ? detailWords(lang, 'timing.noNotifications') : null },
    { label: appString(lang, 'timing_lag_start_source'), value: lag(statedStart, sourceCreated), note: null },
    { label: detailWords(lang, 'timing.lagSourceSeen'), value: lag(sourceCreated, firstSeen), note: null },
    { label: appString(lang, 'timing_lag_seen_notified'), value: lag(firstSeen, notified), note: null },
  ];
}

/** The role of a raw item in words: control-centre message, follow-up n, display text, device, ÖBB message. */
function role(r: string, n: number, lang: Lang): string {
  switch (r) {
    case 'ROOT': return appString(lang, 'tl_root');
    case 'FOLLOW_UP': return appString(lang, 'tl_follow_up', n);
    case 'COPY': return detailWords(lang, 'role.copy');
    case 'DEVICE': return appString(lang, 'category_facility');
    case 'MESSAGE': return detailWords(lang, 'role.message');
    default: return r;
  }
}

/**
 * The raw items behind the incident, after the operator: message items one by one; the per-stop copies of a
 * display text as one line with the number of copies folded in. Items no longer listed say so.
 */
export function sources(incident: IncidentJson, lang: Lang): SourceLine[] {
  const out: SourceLine[] = [{ label: appString(lang, 'detail_operator'), value: labels.operator(incident.operator, lang) }];
  const displayKeys = new Set(incident.parts.filter((p) => p.type === 'DISPLAY').map((p) => p.key));
  const line = (rawId: string, r: string, n: number, present: boolean, copies: number): SourceLine => {
    const notes = [role(r, n, lang)];
    if (copies > 1) notes.push(appPlural(lang, 'detail_copies', copies));
    if (!present) notes.push(appString(lang, 'detail_not_listed'));
    return { label: rawId, value: notes.join(' · ') };
  };
  const copies = new Map<string, IncidentJson['sources']>();
  for (const s of incident.sources) {
    if (displayKeys.has(s.part)) {
      const list = copies.get(s.part);
      if (list) list.push(s);
      else copies.set(s.part, [s]);
      continue;
    }
    out.push(line(s.rawId, s.role, s.n, s.present, 1));
  }
  for (const list of copies.values()) {
    const first = list.reduce((a, b) => (b.rawId < a.rawId ? b : a));
    out.push(line(first.rawId, first.role, first.n, list.some((s) => s.present), list.length));
  }
  return out;
}

const ENTITY: Readonly<Record<string, string>> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ' };

/**
 * ÖBB markup as plain text with line breaks: <br> and the ends of blocks become line breaks, every other tag is
 * dropped, entities are decoded once, spaces collapse, empty lines go. Nothing is ever rendered as markup; this
 * only makes the source's words readable. Null for no text.
 */
export function plainText(s: string | null | undefined): string | null {
  if (s == null) return null;
  const t = s
    .replace(/\r\n?/g, '\n')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<\/?(p|div|li|ul|ol|h[1-6]|tr|table)(\s[^>]*)?>/gi, '\n')
    .replace(/<[^>]*>/g, '')
    .replace(/&(#x[0-9a-f]+|#[0-9]+|[a-z]+);/gi, (m, e: string) => {
      if (e[0] === '#') {
        const cp = e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10);
        return Number.isFinite(cp) && cp > 0 && cp <= 0x10ffff ? String.fromCodePoint(cp) : m;
      }
      return ENTITY[e.toLowerCase()] ?? m;
    });
  const lines = t.split('\n').map((l) => l.replace(/[ \t ]+/g, ' ').trim()).filter((l) => l.length > 0);
  return lines.length ? lines.join('\n') : null;
}

/** The original text of the incident: Wiener Linien as delivered, ÖBB markup as plain text. */
export function originalText(incident: IncidentJson): { title: string | null; body: string | null } {
  const { title: t, body } = incident.text;
  if (incident.operator !== 'OEBB') return { title: t, body };
  return { title: plainText(t), body: plainText(body) };
}

/** The reason text of a lift or escalator, in the source's German. */
export function deviceReason(incident: IncidentJson): string | null {
  const r = incident.causeRaw?.['reason'];
  return typeof r === 'string' && r.trim() ? r : null;
}

/** Where a lift or escalator is, in the source's German. */
export function deviceLocation(incident: IncidentJson): string | null {
  const body = incident.parts.find((p) => p.type === 'DEVICE')?.text?.body;
  return body && body.trim() ? body : null;
}

/** The out-of-service window of a lift or escalator as Wiener Linien states it (ausVon, ausBis), verbatim. */
export function deviceWindow(incident: IncidentJson): { from: string | null; to: string | null } | null {
  const w = incident.extra['window'];
  if (!w || typeof w !== 'object') return null;
  const o = w as Record<string, unknown>;
  const from = typeof o['ausVon'] === 'string' && o['ausVon'].trim() ? o['ausVon'] : null;
  const to = typeof o['ausBis'] === 'string' && o['ausBis'].trim() ? o['ausBis'] : null;
  return from || to ? { from, to } : null;
}
