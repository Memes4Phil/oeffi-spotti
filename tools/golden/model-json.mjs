// The pure projection of the reducer's state into the JSON model of the expected files (fixtures/expected/<scenario>/)
// and of the site: incidents, events, log, health and board. Moved unchanged out of scenario.mjs, so that the golden
// tools, the snapshot job and the site use the very same functions; added are boardOutOf, sourceStateOut and stationsOf.
// No Node modules: this file is bundled by the site.
import { RULES_VERSION, HOUR, himLocations } from './engine.mjs';
import { buildBoard } from './board.mjs';

export const OUTPUT_FILES = ['incidents.json', 'events.json', 'log.json', 'health.json', 'board.json'];

// ---------- instants: ISO-8601 with milliseconds and the Europe/Vienna offset ----------
function viennaOffsetHours(ms) { // EU rule: summer time from the last Sunday of March to the last Sunday of October, 01:00 UTC
  const y = new Date(ms).getUTCFullYear();
  const switchAt = (m) => { const last = new Date(Date.UTC(y, m, 0)); return Date.UTC(y, m - 1, last.getUTCDate() - last.getUTCDay(), 1); };
  return ms >= switchAt(3) && ms < switchAt(10) ? 2 : 1;
}
export function iso(ms) {
  if (ms == null) return null;
  const h = viennaOffsetHours(ms);
  return new Date(ms + h * HOUR).toISOString().slice(0, 23) + (h === 2 ? '+02:00' : '+01:00');
}
const stamp = (ms) => new Date(ms).toISOString().replace(/[-:]/g, '').slice(0, 15) + 'Z';
const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const orNull = (v) => (v === undefined ? null : v);
const nullify = (o) => (o == null ? null : Object.fromEntries(Object.entries(o).map(([k, v]) => [k, orNull(v)])));
const rule = (r) => (r === 'L1g' ? 'L1G' : r);
export const serialize = (v) => JSON.stringify(v, null, 2) + '\n';

// ---------- the model of the expected files ----------
const textOut = (title, body, headRawId) => ({ lang: 'de', title: orNull(title), body: orNull(body), headRawId: orNull(headRawId) });
const lineOut = (l) => ({ id: orNull(l.id), name: l.name, type: orNull(l.type) });
const expOut = (e) => ({ kind: e.kind, at: iso(e.at), precision: orNull(e.precision), from: orNull(e.from), raw: orNull(e.raw) });
const sortMembers = (ms) => [...ms].sort((a, b) => cmp(a.rawId, b.rawId));

function partOut(p, inc, eng) {
  const link = eng.links.find((l) => l.part === p.key && l.incidentId === inc.id && eng.polls[l.pollId - 1].at === p.firstSeen);
  const last = sortMembers([...p.members.values()].filter((m) => m.lastSeen === p.lastSeen));
  const copies = p.d.copies ?? last.length; // copies present in the last poll that saw the part
  const d = p.d;
  const text = p.ptype === 'DISPLAY' ? textOut(null, d.text, last[0]?.rawId)
    : p.ptype === 'DEVICE' ? textOut(d.station, d.body, last[0]?.rawId)
      : textOut(d.title, d.body, p.ptype === 'MESSAGE' ? d.headRawId : last[0]?.rawId);
  return {
    id: `${p.key}@${stamp(p.firstSeen)}`, key: p.key, type: p.ptype,
    link: { rule: rule(link.rule), pollAt: iso(eng.polls[link.pollId - 1].at), evidence: link.evidence ?? null },
    open: p.open, line: p.ptype === 'DISPLAY' ? orNull(d.label) : null, text,
    category: d.category, effect: d.effect, effectRule: orNull(d.rule), severity: d.severity,
    stops: d.stops ?? [], copies,
    statedStart: iso(orNull(d.statedStart)), displayUntil: p.ptype === 'DISPLAY' ? iso(d.displayUntil) : null,
    firstSeen: iso(p.firstSeen), lastSeen: iso(p.lastSeen), firstAbsent: iso(p.end ? p.end.firstAbsent : p.firstAbsent),
    end: p.end ? { at: iso(p.end.at), evidence: p.end.evidence, statedEnd: iso(orNull(p.end.statedEnd)) } : null,
  };
}

export function incidentOut(i, eng) {
  const head = i.parts[0];
  const parts = i.parts.slice().sort((a, b) => cmp(a.key, b.key) || a.firstSeen - b.firstSeen);
  const sources = parts.flatMap((p) => [...p.members.values()].map((m) => ({ p, m })))
    .sort((a, b) => cmp(a.m.rawId, b.m.rawId) || a.m.firstSeen - b.m.firstSeen || a.p.firstSeen - b.p.firstSeen)
    .map(({ p, m }) => ({
      feed: p.source === 'oebb' ? 'oebb.HimSearch' : 'wl.trafficInfoList', category: p.category, rawId: m.rawId, part: p.key,
      role: m.role, n: m.n, firstSeen: iso(m.firstSeen), lastSeen: iso(m.lastSeen), present: !!m.present,
    }));
  const extra = head.ptype === 'DEVICE'
    ? { window: head.d.window ? { ausVon: orNull(head.d.window.from), ausBis: orNull(head.d.window.to) } : null, deviceId: orNull(head.d.deviceId), station: orNull(head.d.station) }
    : {};
  return {
    id: i.id, key: i.key, rulesVersion: RULES_VERSION,
    operator: i.operator, kind: i.kind, category: i.category, status: i.status, longRunning: !!i.longRunning, scope: i.scope,
    cause: i.cause, causeRaw: nullify(i.causeRaw),
    effect: i.effect, effectRule: orNull(i.effectRule), severity: i.severity,
    title: i.title,
    lines: i.lines.map(lineOut),
    stops: i.stops,
    stations: (i.stations || []).map((s) => ({ extId: s.extId, inVienna: s.inVienna })).sort((a, b) => cmp(a.extId, b.extId)),
    activePeriod: { start: iso(i.times.statedStart), end: iso(head.ptype === 'HIM' ? orNull(head.d.periodEnd) : i.end ? i.end.statedEnd : null) },
    expectedEnd: expOut(i.expectedEnd),
    displayUntil: iso(i.displayUntil),
    followUp: i.followUp,
    text: textOut(i.text.title, i.text.body, i.text.headRawId),
    parts: parts.map((p) => partOut(p, i, eng)),
    sources,
    times: { statedStart: iso(i.times.statedStart), sourceCreated: iso(i.times.sourceCreated), firstSeen: iso(i.times.firstSeen), notified: null },
    firstSeenDetail: { kind: i.firstSeenDetail.kind, previousOkPoll: iso(i.firstSeenDetail.previousOkPoll), pollGapMs: i.firstSeenDetail.pollGapMs },
    end: i.end ? { confirmedAt: iso(i.end.confirmedAt), evidence: i.end.evidence, statedEnd: iso(i.end.statedEnd), lastSeen: iso(i.end.lastSeen), firstAbsent: iso(i.end.firstAbsent) } : null,
    extra,
    timeline: i.timeline.map((x) => ({
      at: iso(x.at), type: x.type, rawId: orNull(x.rawId), part: orNull(x.part), n: orNull(x.n), sourceAt: iso(orNull(x.sourceAt)),
      rule: x.rule ? rule(x.rule) : null, evidence: orNull(x.evidence), facets: orNull(x.facets),
      text: x.text ? textOut(x.text.title, x.text.body, x.text.headRawId) : null,
    })),
  };
}

function detailOut(e) {
  switch (e.type) {
    case 'NEW': return { lagMs: e.lagMs, pollGapMs: e.pollGapMs };
    case 'UPDATED': return { facets: e.facets, from: e.from, to: e.to };
    case 'ENDED': return { evidence: e.evidence, endedBetween: e.endedBetween.map(iso), statedEnd: iso(e.statedEnd) };
    case 'MISSED': return { statedEnd: iso(e.statedEnd) };
    case 'BASELINE': return { incidents: e.incidents, rawItems: e.rawItems };
    case 'SOURCE_DOWN': return { why: e.why, fails: e.fails };
    default: return {};
  }
}
export const eventOut = (e) => ({
  id: e.seq, at: iso(e.at), pollId: e.pollId, type: e.type, source: e.source,
  incidentId: orNull(e.incidentId), kind: orNull(e.kind), category: orNull(e.category), severity: orNull(e.severity),
  audience: e.audience, catchUp: !!e.catchUp, wouldNotify: !!e.wouldNotify, notifiedAt: null,
  title: orNull(e.title), lines: e.lines ?? [], detail: detailOut(e),
});

// the state of one source as health.json writes it; null when the engine never saw a poll of that source
export function sourceStateOut(eng, s) {
  const st = eng.src[s];
  if (!st) return null;
  const sorted = (o) => Object.fromEntries(Object.keys(o).sort().map((k) => [k, o[k]]));
  const sent = eng.polls.filter((r) => r.source === s && r.outcome !== 'SKIPPED' && r.outcome !== 'CANCELLED').at(-1);
  const ok = eng.polls.filter((r) => r.source === s && (r.outcome === 'OK' || r.outcome === 'PARTIAL')).at(-1);
  return {
    source: s, seeded: st.seeded, lastAttemptAt: iso(sent?.at ?? null), lastOkAt: iso(st.lastOkAt),
    outcome: sent?.outcome ?? null, why: sent?.why ?? null, consecutiveFails: st.fails, down: st.down,
    lastItemCount: ok?.itemCount ?? null, prevCounts: sorted(st.prevCounts), holds: sorted(st.holds),
  };
}

export function healthOut(eng) {
  const polls = eng.polls.map((r) => ({ pollId: r.id, at: iso(r.at), source: r.source, outcome: r.outcome, why: r.why, itemCount: r.itemCount, changed: r.changed }));
  const sources = Object.keys(eng.src).sort().map((s) => sourceStateOut(eng, s));
  return { polls, sources };
}

function rowOut(r) {
  return { ...r, lines: r.lines.map(lineOut), since: iso(r.since), expectedEnd: expOut(r.expectedEnd), displayUntil: iso(r.displayUntil) };
}
// the board of any set of incidents, for example those of two engines (one per source); incidents never merge across sources
export function boardOutOf(incidents, asOf) {
  const b = buildBoard(incidents, asOf);
  return {
    asOf: iso(b.asOf),
    sections: b.sections.map((s) => ({ id: s.id, incidentCount: s.incidentCount, rows: s.rows.map(rowOut),
      stations: s.stations.map((g) => ({ station: g.station, operator: g.operator, lifts: g.lifts.map(rowOut), escalators: g.escalators.map(rowOut) })) })),
    lineStatus: b.lineStatus.map((c) => ({ line: lineOut(c.line), worst: c.worst, incidentIds: c.incidentIds })),
    hiddenCount: b.hiddenCount,
  };
}
export function boardOut(eng, asOf) {
  return boardOutOf(eng.incidents, asOf);
}

// ÖBB stations by extId: name and coordinates (crd is in micro-degrees) from the denormalized messages the engines
// hold. The newest sighting wins; a missing name or position never hides a known one.
export function stationsOf(engines) {
  const seen = [];
  for (const eng of engines) {
    for (const p of eng.parts) {
      if (p.source !== 'oebb') continue;
      for (const m of p.members.values()) if (m.raw) seen.push(m);
    }
  }
  seen.sort((a, b) => (a.lastSeen ?? 0) - (b.lastSeen ?? 0));
  const out = new Map();
  for (const m of seen) {
    for (const l of himLocations(m.raw)) {
      if (!l.extId) continue;
      const prev = out.get(l.extId) ?? { name: null, lat: null, lon: null };
      const crd = l.crd && Number.isFinite(l.crd.x) && Number.isFinite(l.crd.y) ? l.crd : null;
      out.set(l.extId, {
        name: l.name ?? prev.name,
        lat: crd ? crd.y / 1e6 : prev.lat,
        lon: crd ? crd.x / 1e6 : prev.lon,
      });
    }
  }
  return Object.fromEntries([...out.keys()].sort().map((k) => [k, out.get(k)]));
}

export function outputs(eng, asOf) {
  return {
    'incidents.json': serialize(eng.incidents.slice().sort((a, b) => cmp(a.id, b.id)).map((i) => incidentOut(i, eng))),
    'events.json': serialize(eng.events.map(eventOut)),
    // the reducer writes log rows in the item order of the answer, which is not stable: rows are sorted by poll, then raw id
    'log.json': serialize(eng.log.slice().sort((a, b) => a.pollId - b.pollId || cmp(a.rawId, b.rawId))
      .map((l) => ({ poll: l.pollId, source: l.source, rawId: l.rawId, change: l.change }))),
    'health.json': serialize(healthOut(eng)),
    'board.json': serialize(boardOut(eng, asOf)),
  };
}
