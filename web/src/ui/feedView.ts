// The feed as it is shown, port of the app's FeedView.kt (website.md 5.4). Events are shown one row each, as
// given, except that the lift and escalator events of one poll and type fold into one row. Catch-up rows carry
// the two polls between which the thing happened, so that the rows of one poll can sit under one header.
// One change for two sources: the fold key and the gap map are keyed by source and poll, because each source has
// its own engine and so its own poll numbers. With one source this gives the app's result exactly.
import type {
  Audience, EndEvidence, FeedEventJson, FeedFilter, FeedType, Kind, Operator, Severity, SourceKey,
} from '../contract';
import { parseIso } from './time';

export interface FeedRow {
  /** Unique among the rows: `${source}:${id of the first event}` (website.md 2.1). */
  key: string;
  eventIds: number[];
  at: number;
  type: FeedType;
  audience: Audience;
  incidentId: string | null;
  operator: Operator | null;
  /** The source of the events; also for the rows of the source itself (first check, down, back). */
  source: SourceKey;
  kind: Kind | null;
  lines: string[];
  title: string | null;
  severity: Severity | null;
  catchUp: boolean;
  /** Catch-up rows: the incident appeared between these two polls; the exact time is unknown. */
  seenBetween: [number, number] | null;
  facets: string[];
  endedBetween: [number, number] | null;
  evidence: EndEvidence | null;
  count: number;
  /** A single BASELINE event: the number of incidents it stored (detail.incidents); null otherwise. */
  baselineCount: number | null;
}

const SEVERITY_RANK: Record<Severity, number> = { INFO: 0, WARNING: 1, SEVERE: 2 };
const EVIDENCE: readonly EndEvidence[] = ['SOURCE_STATUS', 'ABSENT_AFTER_STATED_END', 'GAP_SUPERSEDED', 'ABSENT_2'];

const operatorOf = (s: SourceKey): Operator => (s === 'wl' ? 'WL' : 'OEBB');

/**
 * The filter presets. ALL: what was meant for the main audience, source and first-start entries, and lifts;
 * nothing hidden, no escalators, no planned items. DISRUPTIONS: unplanned. PLANNED: works. FACILITIES: lifts and
 * escalators. Hidden events (outside Vienna) pass no filter.
 */
export function feedMatches(filter: FeedFilter, e: FeedEventJson): boolean {
  if (e.audience === 'HIDDEN') return false;
  switch (filter) {
    case 'ALL':
      return e.audience === 'MAIN' || e.audience === 'SYSTEM' || (e.category === 'FACILITY' && e.kind === 'LIFT');
    case 'DISRUPTIONS': return e.category === 'DISRUPTION';
    case 'PLANNED': return e.category === 'WORKS';
    case 'FACILITIES': return e.category === 'FACILITY';
  }
}

/** Keeps the order of the events (newest first, as the radar gives them); a folded row stands where its first event stood. */
export function feedRows(eventsNewestFirst: readonly FeedEventJson[]): FeedRow[] {
  // The gap of a catch-up poll is written on its NEW events; every catch-up row of that poll shares it.
  const gaps = new Map<string, number>();
  for (const e of eventsNewestFirst) {
    const gap = e.detail.pollGapMs;
    if (typeof gap === 'number' && Number.isFinite(gap)) gaps.set(`${e.source}|${e.pollId}`, gap);
  }
  const out: (FeedRow | null)[] = [];
  const folds = new Map<string, { slot: number; gapKey: string; list: FeedEventJson[] }>();
  for (const e of eventsNewestFirst) {
    if (e.category === 'FACILITY' && e.incidentId != null) {
      const key = `${e.source}|${e.pollId}|${e.type}|${e.catchUp}`;
      let fold = folds.get(key);
      if (!fold) {
        fold = { slot: out.length, gapKey: `${e.source}|${e.pollId}`, list: [] };
        folds.set(key, fold);
        out.push(null);
      }
      fold.list.push(e);
    } else {
      out.push(row([e], gaps.get(`${e.source}|${e.pollId}`) ?? null));
    }
  }
  for (const fold of folds.values()) out[fold.slot] = row(fold.list, gaps.get(fold.gapKey) ?? null);
  return out.filter((r): r is FeedRow => r != null);
}

/** The "ended between" bounds of an event as instants; [] when it has none. */
function boundsOf(e: FeedEventJson): number[] {
  const list = e.detail.endedBetween;
  if (!Array.isArray(list)) return [];
  return list.map((s) => parseIso(s)).filter((ms): ms is number => ms != null);
}

function row(group: readonly FeedEventJson[], gap: number | null): FeedRow {
  const first = group[0]!;
  const single = group.length === 1;
  const at = parseIso(first.at) ?? 0;
  // A folded row keeps "ended between" only when all its events agree on it.
  const distinct = [...new Set(group.map((e) => JSON.stringify(boundsOf(e))))];
  const between: number[] = distinct.length === 1 ? (JSON.parse(distinct[0]!) as number[]) : [];
  const appeared = first.type === 'NEW' || first.type === 'REOPENED' || first.type === 'MISSED';
  let severity: Severity | null = null;
  for (const e of group) {
    if (e.severity != null && (severity == null || SEVERITY_RANK[e.severity] > SEVERITY_RANK[severity])) severity = e.severity;
  }
  const evidence = single ? EVIDENCE.find((x) => x === first.detail.evidence) ?? null : null;
  const facets = single && Array.isArray(first.detail.facets) ? first.detail.facets.filter((f): f is string => typeof f === 'string') : [];
  const baseline = first.detail.incidents;
  return {
    key: `${first.source}:${first.id}`,
    eventIds: group.map((e) => e.id),
    at,
    type: first.type,
    audience: first.audience,
    incidentId: single ? first.incidentId : null,
    operator: first.incidentId != null ? operatorOf(first.source) : null,
    source: first.source,
    kind: group.every((e) => e.kind === first.kind) ? first.kind : null,
    lines: [...new Set(group.flatMap((e) => e.lines))],
    title: single ? first.title : null,
    severity,
    catchUp: first.catchUp,
    seenBetween: first.catchUp && appeared && gap != null ? [at - gap, at] : null,
    facets,
    endedBetween: between.length === 2 ? [between[0]!, between[1]!] : null,
    evidence,
    count: group.length,
    baselineCount: single && first.type === 'BASELINE' && typeof baseline === 'number' ? baseline : null,
  };
}
