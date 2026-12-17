// Display functions on top of the incidents (section 2.6 of the incident rules): sections, folded rows,
// station groups and the line status chips. Pure: the board is computed from the open incidents only.
import { sha } from './engine.mjs';

export const SECTIONS = ['NOW', 'PLANNED', 'FACILITIES', 'LONG_RUNNING'];
const FRESH_MS = 150_000; // a source is fresh while its last good answer is not older than this
const SEV = { INFO: 1, WARNING: 2, SEVERE: 3 };
const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);

export function sectionOf(i) {
  if (i.category === 'FACILITY') return 'FACILITIES';
  if (i.category === 'WORKS') return i.longRunning ? 'LONG_RUNNING' : 'PLANNED';
  return 'NOW';
}

// severity descending, then stated start descending (unknown last), then id
export function boardOrder(a, b) {
  const sa = a.times.statedStart, sb = b.times.statedStart;
  return SEV[b.severity] - SEV[a.severity]
    || (sa == null ? (sb == null ? 0 : 1) : sb == null ? -1 : sb - sa)
    || cmp(a.id, b.id);
}

const openParts = (i) => i.parts.filter((p) => p.open).sort((a, b) => cmp(a.key, b.key) || a.firstSeen - b.firstSeen);

// The reducer ends a part only at the second good answer without it. After a pause the first answer would show what
// ended long ago as current, so an incident is left out when the newest good answer lists none of its open parts and
// each was last seen longer ago than the freshness limit.
function goneAfterPause(i) {
  const ps = openParts(i);
  return ps.length > 0 && ps.every((p) => p.firstAbsent != null && p.firstAbsent - p.lastSeen > FRESH_MS);
}

// fold key: incidents whose open parts are all display texts fold when their sets of text hashes are equal
function foldKey(i) {
  const ps = openParts(i);
  if (!ps.length || !ps.every((p) => p.ptype === 'DISPLAY')) return 'I:' + i.id;
  return 'T:' + [...new Set(ps.map((p) => sha(p.d.norm).slice(0, 12)))].sort().join('+');
}

function row(group) {
  const i = group[0];
  const lineMap = new Map();
  for (const x of group) for (const l of x.lines) if (!lineMap.has(l.name)) lineMap.set(l.name, l);
  const lines = [...lineMap.values()].sort((a, b) => cmp(a.name, b.name));
  const starts = group.map((x) => x.times.statedStart).filter((v) => v != null);
  const until = group.map((x) => x.displayUntil).filter((v) => v != null);
  const stops = new Set(group.flatMap((x) => x.stops));
  const title = group.length > 1 ? `${lines.map((l) => l.name).join(', ')}: ${openParts(i).find((p) => p.ptype === 'DISPLAY').d.causeText}` : i.title;
  return {
    rowId: i.id, incidentIds: group.map((x) => x.id), operator: i.operator, kind: i.kind, lines, title,
    severity: i.severity, effect: i.effect, effectRule: i.effectRule, status: i.status, scope: i.scope,
    since: starts.length ? Math.min(...starts) : null, expectedEnd: i.expectedEnd, displayUntil: until.length ? Math.max(...until) : null,
    stopCount: stops.size, firstSeenKind: i.firstSeenDetail.kind,
  };
}

function stationOf(i) {
  if (i.operator === 'OEBB') return i.stations[0]?.extId ?? i.id;
  return i.parts[0].d.station ?? i.title;
}

export function buildBoard(incidents, asOf) {
  const open = incidents.filter((i) => i.status !== 'RESOLVED');
  const hiddenCount = open.filter((i) => i.scope === 'ELSEWHERE').length;
  const shown = open.filter((i) => i.scope !== 'ELSEWHERE' && !goneAfterPause(i));
  const sections = SECTIONS.map((id) => {
    const list = shown.filter((i) => sectionOf(i) === id).sort(boardOrder);
    if (id === 'FACILITIES') {
      const groups = new Map();
      for (const i of list) {
        const k = stationOf(i) + '\u0000' + i.operator;
        (groups.get(k) ?? groups.set(k, { station: stationOf(i), operator: i.operator, lifts: [], escalators: [] }).get(k))
          [i.kind === 'ESCALATOR' ? 'escalators' : 'lifts'].push(row([i]));
      }
      const stations = [...groups.values()].sort((a, b) => cmp(a.station, b.station) || cmp(a.operator, b.operator));
      return { id, incidentCount: list.length, rows: [], stations };
    }
    const folds = new Map();
    for (const i of list) { const k = foldKey(i); (folds.get(k) ?? folds.set(k, []).get(k)).push(i); }
    return { id, incidentCount: list.length, rows: [...folds.values()].map(row), stations: [] };
  });
  // one chip per line affected by an active incident of the sections NOW and PLANNED
  const chips = new Map();
  for (const i of shown.filter((x) => x.status === 'ACTIVE' && ['NOW', 'PLANNED'].includes(sectionOf(x))).sort((a, b) => cmp(a.id, b.id))) {
    for (const l of i.lines) {
      const c = chips.get(l.name) ?? chips.set(l.name, { line: l, worst: i.severity, incidentIds: [] }).get(l.name);
      if (SEV[i.severity] > SEV[c.worst]) c.worst = i.severity;
      c.incidentIds.push(i.id);
    }
  }
  const lineStatus = [...chips.values()].sort((a, b) => cmp(a.line.name, b.line.name));
  return { asOf, sections, lineStatus, hiddenCount };
}
