// The report text of the report hub (website.md 5.6): a ready German text from the context of an incident, to be
// copied and pasted into an operator's own form. Always German, whatever the language of the page. Pure; nothing
// here sends anything, and the text never goes into a URL.
import type { IncidentJson, Operator, StationInfo } from '../contract';
import { parseIso, viennaParts } from '../ui/time';
import { deviceLocation } from '../ui/detailModel';

export type ReportKind = 'DELAY' | 'CANCELLED' | 'DISRUPTION' | 'FACILITY' | 'CONFIRMATION' | 'OTHER';
export const REPORT_KINDS: readonly ReportKind[] = ['DELAY', 'CANCELLED', 'DISRUPTION', 'FACILITY', 'CONFIRMATION', 'OTHER'];

export interface ReportDraft {
  incidentId: string | null; operator: Operator | null; line: string; direction: string; stop: string; at: number; kind: ReportKind; note: string;
}

/** Where the draft lives for the visit: the view state of the page (ViewContext.ui), never stored. */
export const DRAFT_KEY = 'report.draft';

/** True for a value that is a whole draft (the view state may hold anything). */
export function isDraft(v: unknown): v is ReportDraft {
  if (!v || typeof v !== 'object') return false;
  const d = v as Record<string, unknown>;
  return (d['incidentId'] === null || typeof d['incidentId'] === 'string')
    && (d['operator'] === null || d['operator'] === 'WL' || d['operator'] === 'OEBB')
    && typeof d['line'] === 'string' && typeof d['direction'] === 'string' && typeof d['stop'] === 'string'
    && typeof d['at'] === 'number' && Number.isFinite(d['at']) && typeof d['note'] === 'string'
    && REPORT_KINDS.some((k) => k === d['kind']);
}

/** The draft of the view state when it belongs to [incidentId] (null: no context), else null. */
export function storedDraft(ui: Readonly<Record<string, unknown>>, incidentId: string | null): ReportDraft | null {
  const v = ui[DRAFT_KEY];
  return isDraft(v) && v.incidentId === incidentId ? v : null;
}

/** The word of the first line per kind: Verspätung, Ausfall, Störung, Aufzug außer Betrieb, Hinweis. */
const HEADLINE: Record<ReportKind, string> = {
  DELAY: 'Verspätung',
  CANCELLED: 'Ausfall',
  DISRUPTION: 'Störung',
  FACILITY: 'Aufzug außer Betrieb',
  CONFIRMATION: 'Störung',
  OTHER: 'Hinweis',
};

const CLOSING = 'Ich ersuche um eine Bestätigung dieser Störung für meinen Arbeitgeber bzw. meine Schule.';

const pad2 = (n: number): string => String(n).padStart(2, '0');

/** "13.12.2026", Vienna calendar day. */
export function germanDate(ms: number): string {
  const p = viennaParts(ms);
  return `${pad2(p.d)}.${pad2(p.mo)}.${p.y}`;
}

/** "13.12.2026, 15:56 Uhr", Vienna wall time. */
export function germanTime(ms: number): string {
  const p = viennaParts(ms);
  return `${germanDate(ms)}, ${pad2(p.h)}:${pad2(p.mi)} Uhr`;
}

/** The value of a datetime-local input for [ms] in Vienna wall time: "2026-12-13T15:56". */
export function viennaInputValue(ms: number): string {
  const p = viennaParts(ms);
  return `${String(p.y).padStart(4, '0')}-${pad2(p.mo)}-${pad2(p.d)}T${pad2(p.h)}:${pad2(p.mi)}`;
}

/**
 * The instant of a datetime-local value read as Vienna wall time, whatever the device zone; null when unreadable.
 * In the hour that exists twice (end of summer time) the earlier one is taken; a time that does not exist (start
 * of summer time) moves forward by the hour skipped.
 */
export function parseViennaInput(value: string): number | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?$/.exec(value.trim());
  if (!m) return null;
  const [y, mo, d, h, mi] = [m[1], m[2], m[3], m[4], m[5]].map(Number) as [number, number, number, number, number];
  if (mo < 1 || mo > 12 || d < 1 || d > 31 || h > 23 || mi > 59) return null;
  const wall = Date.UTC(y, mo - 1, d, h, mi);
  for (const offset of [7_200_000, 3_600_000]) {
    const t = wall - offset;
    const p = viennaParts(t);
    if (p.y === y && p.mo === mo && p.d === d && p.h === h && p.mi === mi) return t;
  }
  return wall - 3_600_000;
}

/** Names of the incident's lines, "18" or "U2, U3". */
function lineNames(incident: IncidentJson): string {
  return incident.lines.map((l) => l.name).join(', ');
}

/** The station of the incident: the lift's or escalator's station, else the first named ÖBB station (Vienna first). */
function stopOf(incident: IncidentJson, stations: Readonly<Record<string, StationInfo>>): string {
  if (incident.operator === 'WL') {
    if (incident.kind === 'LIFT' || incident.kind === 'ESCALATOR') {
      const s = incident.extra['station'];
      return typeof s === 'string' && s.trim() ? s : incident.title;
    }
    return '';
  }
  const named = incident.stations
    .map((s) => ({ s, name: stations[s.extId]?.name ?? null }))
    .filter((x): x is { s: IncidentJson['stations'][number]; name: string } => typeof x.name === 'string' && x.name.trim() !== '');
  const best = named.find((x) => x.s.inVienna) ?? named[0];
  return best ? best.name : '';
}

/** The kind a report about [incident] most likely is. */
function defaultKind(incident: IncidentJson | null): ReportKind {
  if (!incident) return 'DELAY';
  if (incident.category === 'FACILITY') return 'FACILITY';
  if (incident.category === 'DISRUPTION') return 'DISRUPTION';
  return 'OTHER';
}

/** A draft prefilled from the incident (or empty without one); the time is now. */
export function draftFrom(
  incident: IncidentJson | null, stations: Readonly<Record<string, StationInfo>>, now: number, kind?: ReportKind,
): ReportDraft {
  return {
    incidentId: incident?.id ?? null,
    operator: incident?.operator ?? null,
    line: incident ? lineNames(incident) : '',
    direction: '',
    stop: incident ? stopOf(incident, stations) : '',
    at: now,
    kind: kind ?? defaultKind(incident),
    note: '',
  };
}

/**
 * The reference of the message: the root raw id of a Wiener Linien control-centre message (also when only a
 * follow-up was seen), the raw id of a lift or escalator, the hid of an ÖBB message. Display-only incidents have none.
 */
export function referenceOf(incident: IncidentJson): string | null {
  if (incident.operator === 'OEBB') {
    return incident.sources.find((s) => s.role === 'MESSAGE')?.rawId ?? incident.text.headRawId ?? null;
  }
  const messages = incident.parts.filter((p) => p.type === 'MESSAGE');
  const message = messages.find((p) => p.open) ?? messages[0];
  if (message) return message.key.startsWith('wl:lang:') ? message.key.slice('wl:lang:'.length) : message.key;
  return incident.sources.find((s) => s.role === 'DEVICE')?.rawId ?? null;
}

/** The source's own words for the message line: the title; for a lift or escalator the station and where it is. */
function quoted(incident: IncidentJson): string {
  if (incident.kind === 'LIFT' || incident.kind === 'ESCALATOR') {
    const where = deviceLocation(incident);
    return where ? `${incident.title}, ${where}` : incident.title;
  }
  return incident.title;
}

/** The first line: the kind, then the line or the station, then the day: "Störung Linie 18 am 13.12.2026". */
function headline(d: ReportDraft, incident: IncidentJson | null): string {
  const line = d.line.trim();
  const stop = d.stop.trim();
  const lines = line ? (/[,;/]/.test(line) ? `Linien ${line}` : `Linie ${line}`) : null;
  const facility = d.kind === 'FACILITY';
  const word = facility && incident?.kind === 'ESCALATOR' ? 'Rolltreppe außer Betrieb' : HEADLINE[d.kind];
  const subject = facility ? (stop ? `Station ${stop}` : lines) : (lines ?? (stop ? `Haltestelle ${stop}` : null));
  return [word, subject, `am ${germanDate(d.at)}`].filter((x): x is string => Boolean(x)).join(' ');
}

/**
 * The report text, German always (5.6). Empty fields are left out; the message line names the operator, the
 * source's title and its reference; the closing request only for a confirmation.
 */
export function composeReport(d: ReportDraft, incident: IncidentJson | null): string {
  const fields: string[] = [];
  const add = (label: string, value: string): void => {
    const v = value.trim();
    if (v) fields.push(`${label}: ${v}`);
  };
  add('Linie', d.line);
  add('Richtung', d.direction);
  add('Haltestelle', d.stop);
  fields.push(`Zeit: ${germanTime(d.at)}`);
  if (incident) {
    const who = incident.operator === 'WL' ? 'der Wiener Linien' : 'der ÖBB';
    const ref = referenceOf(incident);
    fields.push(`Meldung ${who}: „${quoted(incident)}“${ref ? ` (Referenz ${ref})` : ''}`);
  }
  add('Beobachtung', d.note);
  const out = [headline(d, incident), '', ...fields];
  if (d.kind === 'CONFIRMATION') out.push('', CLOSING);
  return out.join('\n');
}

/**
 * The evidence template for ÖBB passenger rights (5.6): train, stop, scheduled and actual time as blanks to fill
 * in; the message's period and when it was first seen in this browser from the incident. German always.
 */
export function composeEvidence(d: ReportDraft, incident: IncidentJson | null): string {
  const blank = '________';
  const out = ['Nachweis Zugverspätung', '', `Zug: ${blank}`, `Haltestelle: ${d.stop.trim() || blank}`,
    `Planmäßige Zeit: ${blank}`, `Tatsächliche Zeit: ${blank}`, `Datum: ${germanDate(d.at)}`];
  if (incident) {
    const ref = referenceOf(incident);
    out.push(`Meldung der ÖBB: „${quoted(incident)}“${ref ? ` (Referenz ${ref})` : ''}`);
    const start = parseIso(incident.activePeriod.start);
    const end = parseIso(incident.activePeriod.end);
    if (start != null || end != null) {
      out.push(`Zeitraum laut Meldung: ${start != null ? germanTime(start) : '?'} bis ${end != null ? germanTime(end) : '?'}`);
    }
    const seen = parseIso(incident.times.firstSeen);
    if (seen != null) out.push(`Meldung zuerst gesehen: ${germanTime(seen)}`);
  }
  return out.join('\n');
}
