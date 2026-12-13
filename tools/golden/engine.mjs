// Reference reducer for the phase 1 incident rules (rules version 1).
// Layers: raw item -> part (strict key from one item's fields) -> incident (stored group of parts) -> display.
// Plain ECMAScript module for Node, no dependencies. The expected files under fixtures/expected/ are written
// from this reducer by generate.mjs; the Kotlin core must reproduce them.
// All instants are epoch milliseconds. Wiener Linien times carry their own offset; ÖBB dates are local Vienna time.
import { sha256Hex } from './sha256.mjs';

export const RULES_VERSION = 1;

export const sha = (s) => sha256Hex(s);
const sortKeys = (v) => Array.isArray(v) ? v.map(sortKeys)
  : v && typeof v === 'object' ? Object.fromEntries(Object.keys(v).sort().map((k) => [k, sortKeys(v[k])])) : v;
export const canon = (o) => JSON.stringify(sortKeys(o));
export const N1 = (t) => (t ?? '').normalize('NFC').replace(/\r\n?/g, '\n').split('\n')
  .map((l) => l.replace(/[ \t ]+/g, ' ').trim()).filter(Boolean).join('\n');
export const wlTime = (s) => (s ? Date.parse(s.replace(/([+-]\d{2})(\d{2})$/, '$1:$2')) : null);
export const MIN = 60_000, HOUR = 3_600_000, DAY = 86_400_000;
export const C = {
  ABSENT_POLLS: 2, REOPEN_TEXT_MS: 30 * MIN, REOPEN_ID_MS: 24 * HOUR, CATCH_UP_MS: 20 * MIN, GAP_SPLIT_MS: 30 * MIN,
  LONG_RUNNING_MS: 14 * DAY, DOWN_FAILS: 3, GUARD_MIN: 5, GUARD_HOLD: 5, PLANNED_LEAD_MS: 60_000,
  BOX: { x0: 16180000, x1: 16580000, y0: 48110000, y1: 48330000 },
};
const slug = (s) => s.toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss')
  .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

// ---------- effect / severity table (first match wins) ----------
export const EFFECT_ROWS = [
  ['nachwirkung', 'SIGNIFICANT_DELAYS', 'INFO', /nach einer? (fahrtbehinderung|störung|betriebsstörung|betriebsunterbrechung)/],
  ['kein_betrieb', 'NO_SERVICE', 'SEVERE', /\bkein betrieb\b|fährt (derzeit )?nicht|verkehrt (derzeit )?nicht|betrieb (ist )?(eingestellt|unterbrochen)|\bkeine (\S+ ){0,3}\S*züge\b/],
  ['umleitung', 'DETOUR', 'WARNING', /umleitung|umgeleitet/],
  ['kurzfuehrung', 'REDUCED_SERVICE', 'WARNING', /betrieb (nur )?(ab|bis|zwischen)\b|kurzgeführt|kurzführung|geteilt geführt|schienenersatzverkehr|zugausfall|teilausfall/],
  ['kein_halt', 'MODIFIED_SERVICE', 'WARNING', /\bkein halt\b|haltausfall|halte? entf|halten nicht|aufgelassen|\bsperre\b|gesperrt/],
  ['fahrtbehinderung', 'SIGNIFICANT_DELAYS', 'WARNING', /fahrtbehinderung/],
  ['unregelmaessig', 'SIGNIFICANT_DELAYS', 'INFO', /unregelmäßig|unterschiedlichen? intervall|verspätung|längere[nr]? wartezeit/],
  ['halt_verlegt', 'STOP_MOVED', 'INFO', /(züge|busse) halten|halten bei|einstieg|ersatzhaltestelle/],
  ['fahrplan', 'MODIFIED_SERVICE', 'INFO', /geänderte[nr]? fahrzeit|vorverlegt/],
];
const SEV = { INFO: 1, WARNING: 2, SEVERE: 3 };
export function effectOf(text, category) {
  const flat = N1(text).replace(/\n/g, ' ').toLowerCase();
  for (let i = 0; i < EFFECT_ROWS.length; i++) {
    const [id, effect, severity, re] = EFFECT_ROWS[i];
    if (re.test(flat)) return { rule: id, row: i, effect, severity };
  }
  return { rule: null, row: 99, effect: 'UNKNOWN_EFFECT', severity: category === 'DISRUPTION' ? 'WARNING' : 'INFO' };
}
// planned causes are matched on the cause line only and anchored, so that a stop name inside an instruction line ("Marathonweg", "Naschmarkt") can never match
const PLANNED_CAUSE = /^(gleisbauarbeiten|bauarbeiten|baustelle|gleisbau|umbau|sanierung|erneuerung|einkaufssamstag|veranstaltung|straßenfest|silvester|marathon|feiertag)(?![a-zäöüß])/i;
const PLANNED_NOTICE = /\baufgelassen\b|^sperre\b/i;
const OPEN_WORDS = /nicht absehbar|bis auf weiteres|auf unbestimmte zeit/i;
const CAUSE_WL = { accident: 'ACCIDENT', demonstration: 'DEMONSTRATION', 'defective vehicle': 'TECHNICAL_PROBLEM',
  'emergency medical services': 'MEDICAL_EMERGENCY', 'heavy traffic': 'OTHER_CAUSE', 'vehicle on the line': 'OTHER_CAUSE',
  'undefined alert cause': 'UNKNOWN_CAUSE' };
// cause of a lift or escalator outage from its reason
const causeFromWord = (t) => /bauarbeiten|baustelle|gleisbau|umbau/i.test(t) ? 'CONSTRUCTION' : /demonstration/i.test(t) ? 'DEMONSTRATION'
  : /verkehrsunfall|unfall/i.test(t) ? 'ACCIDENT' : /rettungseinsatz/i.test(t) ? 'MEDICAL_EMERGENCY' : /polizeieinsatz/i.test(t) ? 'POLICE_ACTIVITY'
  : /schadhaft|defekt|technisch/i.test(t) ? 'TECHNICAL_PROBLEM' : /erneuerung|wartung|instandsetzung/i.test(t) ? 'MAINTENANCE' : 'UNKNOWN_CAUSE';
// cause of a display text: only the five words of section 5.1
const causeFromDisplay = (t) => /bauarbeiten/i.test(t) ? 'CONSTRUCTION' : /demonstration/i.test(t) ? 'DEMONSTRATION'
  : /unfall/i.test(t) ? 'ACCIDENT' : /rettungseinsatz/i.test(t) ? 'MEDICAL_EMERGENCY' : /polizeieinsatz/i.test(t) ? 'POLICE_ACTIVITY' : 'UNKNOWN_CAUSE';

// ---------- kurz text: cause word ----------
const HEADLINE = /^(U[1-6]|\d{1,3}[AB]?|[DO]|N\d{1,2}|WLB)\s+(Störung|Betriebsstörung)$/;
const EFFECT_WORD = /^(fahrtbehinderung|störung|betriebsstörung|verspätung(en)?|kein halt|kein betrieb|umleitung|kurzführung)$/i;
const INSTRUCTION = /^(betrieb (nur )?(ab|bis|zwischen)|züge halten|busse halten|umleitung|kein betrieb|kein halt|einstieg|bis \d|no stop|until )/i;
export function kurzCause(text) {
  const ls = text.split('\n');
  const m = HEADLINE.exec(ls[0]);
  if (m) return { headlineLine: m[1], cause: m[2], generic: true };
  if (EFFECT_WORD.test(ls[0])) {
    if (ls[1] && !INSTRUCTION.test(ls[1])) return { cause: ls[1].replace(/^wegen\s+/i, ''), generic: false };
    return { cause: ls[0], generic: true };
  }
  return { cause: ls[0], generic: false };
}

// ---------- source adapters ----------
export function readWl(bodyText) {
  let j;
  try { j = JSON.parse(bodyText); } catch { return { outcome: 'REFUSED', why: 'non_json' }; }
  if (!j || typeof j !== 'object' || Array.isArray(j)) return { outcome: 'REFUSED', why: 'non_json' };
  const mc = j.message?.messageCode;
  if (Number(mc) !== 1) return { outcome: 'REFUSED', why: 'mc_' + String(mc ?? 'none') };
  if (!j.data || typeof j.data !== 'object') return { outcome: 'REFUSED', why: 'no_data' };
  const usual = { 1: 'aufzugsinfo', 2: 'stoerunglang', 3: 'stoerungkurz', 4: 'fahrtreppeninfo' };
  const cats = { ...usual };
  for (const c of j.data.trafficInfoCategories || []) if (Number.isInteger(c?.id) && c.name) cats[c.id] = c.name;
  const items = [], seen = new Set(), anomalies = [];
  for (const t of j.data.trafficInfos || []) {
    if (!t?.name) { anomalies.push('item_without_name'); continue; }
    if (seen.has(t.name)) { anomalies.push('duplicate_name'); continue; }
    seen.add(t.name);
    const category = cats[t.refTrafficInfoCategoryId] ?? 'unknown';
    // the category name comes from the answer's list: when it is not the usual name of its id it is part of the hash,
    // so that a renamed category is a changed item in the log and the replay reads the item with its category
    const plain = sha(canon(t)).slice(0, 16);
    const hash = usual[t.refTrafficInfoCategoryId] === category ? plain : sha(plain + '\n' + category).slice(0, 16);
    items.push({ source: 'wl', rawId: t.name, category, hash, raw: t });
  }
  return { outcome: 'OK', items, anomalies, serverTime: wlTime(j.message?.serverTime) };
}
// ---------- Europe/Vienna wall time ----------
// offset at an instant: summer time from the last Sunday of March to the last Sunday of October, 01:00 UTC
export function viennaOffsetAt(ms) {
  const y = new Date(ms).getUTCFullYear();
  const switchAt = (m) => { const last = new Date(Date.UTC(y, m, 0)); return Date.UTC(y, m - 1, last.getUTCDate() - last.getUTCDay(), 1); };
  return (ms >= switchAt(3) && ms < switchAt(10) ? 2 : 1) * HOUR;
}
// a local wall time to an instant (month 0-based, fields may overflow like Date.UTC); in the autumn overlap the
// earlier (summer) instant, in the spring gap the time is moved forward by the gap, as java.time does
export function viennaLocal(y, mo, d, h = 0, mi = 0, s = 0) {
  const naive = Date.UTC(y, mo, d, h, mi, s);
  return viennaOffsetAt(naive - 2 * HOUR) === 2 * HOUR ? naive - 2 * HOUR : naive - HOUR;
}
// the local calendar day of an instant: [year, month (0-based), day]
function viennaDay(ms) {
  const l = new Date(ms + viennaOffsetAt(ms));
  return [l.getUTCFullYear(), l.getUTCMonth(), l.getUTCDate()];
}
const himTime = (d, t) => {
  if (!d || !/^\d{8}$/.test(d)) return null;
  const c = t && /^\d{6}/.test(t) ? t : '000000';
  return viennaLocal(+d.slice(0, 4), +d.slice(4, 6) - 1, +d.slice(6, 8), +c.slice(0, 2), +c.slice(2, 4), +c.slice(4, 6));
};
export function readHim(bodyText, maxNum = 100) {
  let j;
  try { j = JSON.parse(bodyText); } catch { return { outcome: 'REFUSED', why: 'non_json' }; }
  if (j?.err !== 'OK') return { outcome: 'REFUSED', why: 'err_' + (j?.err ?? 'none') };
  const svc = j.svcResL?.[0];
  if (!svc) return { outcome: 'REFUSED', why: 'no_svc' };
  if (svc.err !== 'OK') return { outcome: 'REFUSED', why: 'svc_' + svc.err };
  const res = svc.res || {}, c = res.common || {};
  const loc = (ix) => { const l = c.locL?.[ix]; return l ? { extId: l.extId ?? null, name: l.name ?? null, crd: l.crd ? { x: l.crd.x, y: l.crd.y } : null } : null; };
  const items = [], seen = new Set(), anomalies = [];
  for (const m of res.msgL || []) {
    if (!m?.hid || seen.has(m.hid)) { anomalies.push(m?.hid ? 'duplicate_hid' : 'msg_without_hid'); continue; }
    seen.add(m.hid);
    const d = { ...m };
    if (m.fLocX != null) d.fLoc = loc(m.fLocX);
    if (m.tLocX != null) d.tLoc = loc(m.tLocX);
    delete d.fLocX; delete d.tLocX;
    d.edges = (m.edgeRefL || []).map((e) => { const x = c.himMsgEdgeL?.[e] || {}; const o = { ...x }; if (x.fLocX != null) o.fLoc = loc(x.fLocX); if (x.tLocX != null) o.tLoc = loc(x.tLocX); delete o.fLocX; delete o.tLocX; return o; });
    d.events = (m.eventRefL || []).map((e) => { const x = c.himMsgEventL?.[e] || {}; const o = { ...x }; if (x.fLocX != null) o.fLoc = loc(x.fLocX); if (x.tLocX != null) o.tLoc = loc(x.tLocX); delete o.fLocX; delete o.tLocX; return o; });
    d.cats = (m.catRefL || []).map((x) => c.himMsgCatL?.[x]?.id ?? null);
    delete d.edgeRefL; delete d.eventRefL; delete d.catRefL; delete d.icoX;
    if (d.pubChL) d.pubChL = d.pubChL.map((p) => { const q = { ...p }; delete q.uRefL; return q; });
    items.push({ source: 'oebb', rawId: m.hid, category: 'him', hash: sha(canon(d)).slice(0, 16), raw: d });
  }
  return { outcome: 'OK', items, anomalies, capped: (res.msgL || []).length >= maxNum };
}
const inBox = (crd, box = C.BOX) => !!crd && crd.x >= box.x0 && crd.x <= box.x1 && crd.y >= box.y0 && crd.y <= box.y1;
export function himLocations(d) {
  const m = new Map();
  const add = (l) => { if (l) m.set(l.extId ?? l.name, l); };
  add(d.fLoc); add(d.tLoc);
  for (const e of d.edges || []) { add(e.fLoc); add(e.tLoc); }
  for (const e of d.events || []) { add(e.fLoc); add(e.tLoc); }
  return [...m.values()];
}
export function himScope(d, box = C.BOX) {
  const L = himLocations(d);
  if (!L.length) return 'UNKNOWN';
  const n = L.filter((l) => inBox(l.crd, box)).length;
  return n === L.length ? 'LOCAL' : n > 0 ? 'TOUCHES' : 'ELSEWHERE';
}
const stripTags = (s) => (s ?? '').replace(/<[^>]+>/g, ' ');

// ---------- raw item -> part ----------
export function partRef(item) {
  const t = item.raw;
  if (item.source === 'oebb') {
    const m = /^HIM_FREETEXT_(\d+)$/.exec(item.rawId);
    return { key: 'oebb:him:' + (m ? m[1] : item.rawId), ptype: 'HIM', role: 'MESSAGE', n: 0 };
  }
  switch (item.category) {
    case 'stoerunglang': {
      const root = t.parentName || t.name;
      const f = t.name === root ? 0 : (new RegExp('^' + root.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '-F(\\d+)$').exec(t.name)?.[1]);
      if (f === undefined) return { key: 'wl:lang:' + t.name, ptype: 'MESSAGE', role: 'ROOT', n: 0, anomaly: 'parent_mismatch' };
      return { key: 'wl:lang:' + root, ptype: 'MESSAGE', role: f === 0 ? 'ROOT' : 'FOLLOW_UP', n: +f };
    }
    case 'stoerungkurz': {
      const h12 = sha(N1(t.title)).slice(0, 12);
      let m;
      if ((m = /^R(\d+)-(\d+)$/.exec(t.name))) return { key: `wl:kurz:${m[2]}:${h12}`, ptype: 'DISPLAY', role: 'COPY', n: 0, lineId: +m[2], stopId: +m[1] };
      if ((m = /^S(\d+)$/.exec(t.name))) return { key: `wl:kurz:S:${h12}`, ptype: 'DISPLAY', role: 'COPY', n: 0, lineId: null, stopId: +m[1] };
      return { key: 'wl:kurz:raw:' + t.name, ptype: 'DISPLAY', role: 'COPY', n: 0, lineId: null, anomaly: 'kurz_name_shape' };
    }
    case 'aufzugsinfo': return { key: 'wl:lift:' + t.name, ptype: 'DEVICE', role: 'DEVICE', n: 0, kind: 'LIFT' };
    case 'fahrtreppeninfo': return { key: 'wl:esc:' + t.name, ptype: 'DEVICE', role: 'DEVICE', n: 0, kind: 'ESCALATOR' };
    default: return { key: 'wl:other:' + t.name, ptype: 'DEVICE', role: 'DEVICE', n: 0, kind: 'STOP', anomaly: 'unknown_category' };
  }
}

// ---------- part facts, computed from the members present in this poll ----------
function describePart(part, t, lineTable, prev) {
  const present = [...part.members.values()].filter((m) => m.present);
  const d = part.d ?? (part.d = {});
  if (part.ptype === 'MESSAGE') {
    const liveM = present.filter((m) => m.raw.status !== 'resolved');
    const pool = liveM.length ? liveM : present;
    const head = pool.slice().sort((a, b) => b.n - a.n || (a.rawId < b.rawId ? -1 : 1))[0];
    const r = head.raw;
    d.live = liveM.length > 0;
    // the members that are not "resolved": an end by source status needs every one of them listed and resolved
    d.liveMembers = liveM.map((m) => m.rawId).sort();
    d.headRawId = head.rawId; d.headN = head.n;
    d.title = r.title ?? null; d.body = r.description ?? null;
    d.reasonName = (r.reasonName && r.reasonName !== 'undefined') ? r.reasonName : null;
    d.titleTail = (r.title || '').includes(': ') ? r.title.slice(r.title.indexOf(': ') + 2) : null;
    // the lines are the union over the live members, the head's first: a follow-up adds lines and never narrows them
    // (decision 2026-12-13, build 7); a member that was live in the previous successful poll and is missing now is
    // held over once with its lines as they were then (two-poll rule)
    const heldOver = [...part.members.values()].filter((m) => !m.present && prev?.get(m.rawId) && prev.get(m.rawId).raw.status !== 'resolved')
      .map((m) => ({ rawId: m.rawId, n: m.n, raw: prev.get(m.rawId).raw }));
    const byName = new Map();
    for (const m of [head, ...[...pool, ...heldOver].filter((x) => x !== head).sort((a, b) => b.n - a.n || (a.rawId < b.rawId ? -1 : 1))]) {
      // as the app's PartFacts.linesOf: details without a line name are dropped; none left means relatedLines
      const det = (m.raw.relatedLinesDetails || []).filter((x) => x && x.lineName != null)
        .map((x) => ({ id: x.lineId ?? null, name: x.lineName, type: x.vehicleType ?? null }));
      for (const l of (det.length ? det : (m.raw.relatedLines || []).map((n) => ({ id: null, name: n, type: null })))) if (!byName.has(l.name)) byName.set(l.name, l);
    }
    d.lines = [...byName.values()];
    d.stops = [...new Set(present.flatMap((m) => m.raw.relatedStops || []))].sort((a, b) => a - b);
    const period = wlTime(r.time?.end) && wlTime(r.time?.start) ? wlTime(r.time.end) - wlTime(r.time.start) : 0;
    d.category = PLANNED_CAUSE.test(d.reasonName || '') || PLANNED_CAUSE.test(d.titleTail || '') || (d.live && period >= DAY) ? 'WORKS' : 'DISRUPTION';
    Object.assign(d, effectOf(d.body || d.title || '', d.category));
    d.cause = CAUSE_WL[r.alertCause] ?? 'OTHER_CAUSE';
    d.causeRaw = { alertCauseId: r.alertCauseId, alertCause: r.alertCause, reasonId: r.reasonId, reasonName: r.reasonName };
    d.statedStart = wlTime(r.time?.start);
    const root = [...part.members.values()].find((m) => m.n === 0);
    d.sourceCreated = root ? wlTime(root.raw.time?.created) : null;
    d.followUp = Math.max(...[...part.members.values()].map((m) => m.n));
    d.textHash = sha(N1(d.title) + '\n' + N1(d.body)).slice(0, 16);
    d.statedEnd = liveM.length ? null : Math.max(...present.map((m) => wlTime(m.raw.time?.end) ?? 0)) || null;
    // the end stated in a field, for an end by absence: time.end of the head while it is active
    d.fieldEnd = d.live ? wlTime(r.time?.end) : null;
    d.periodMs = period;
    // expected end from the head member
    d.exp = { kind: 'UNKNOWN', at: null, precision: null, from: null, raw: null };
    if (d.live) {
      const om = OPEN_WORDS.exec(d.body || '');
      const vm = /Voraussichtliche Dauer:\s*(\d{1,2})[:.](\d{2})\s*Uhr/.exec(d.body || '');
      if (om) d.exp = { kind: 'NOT_FORESEEABLE', at: null, precision: null, from: 'text', raw: om[0] };
      else if (vm) d.exp = { kind: 'AT', at: clockOn(d.statedStart, +vm[1], +vm[2]), precision: 'MINUTE', from: 'text', raw: vm[0] };
      else if (r.time?.end) d.exp = { kind: 'AT', at: wlTime(r.time.end), precision: 'MINUTE', from: 'field:time.end', raw: r.time.end };
    }
  } else if (part.ptype === 'DISPLAY') {
    const first = present.slice().sort((a, b) => (a.rawId < b.rawId ? -1 : 1))[0];
    d.live = true;
    d.text = first.raw.title; d.norm = N1(first.raw.title); d.headRawId = first.rawId;
    const lbl = present.map((m) => m.raw.relatedLines?.[0]).find(Boolean);
    const cz = kurzCause(d.norm);
    d.causeText = cz.cause; d.causeSlug = slug(cz.cause); d.generic = cz.generic;
    d.lineId = part.ref.lineId ?? null;
    d.label = lbl ?? (d.lineId ? (lineTable.get(d.lineId) ?? '#' + d.lineId) : (d.lineId === 0 ? (cz.headlineLine ?? null) : null));
    d.labelFrom = lbl ? 'relatedLines' : d.lineId ? (lineTable.has(d.lineId) ? 'lineTable' : 'id') : cz.headlineLine ? 'headline' : null;
    for (const m of present) for (const s of m.raw.relatedStops || []) part.stopsEver.add(s);
    d.stops = [...new Set(present.flatMap((m) => m.raw.relatedStops || []))].sort((a, b) => a - b);
    const starts = present.map((m) => wlTime(m.raw.time?.start)).filter(Boolean);
    part.minStart = Math.min(part.minStart ?? Infinity, ...starts);
    d.statedStart = part.minStart === Infinity ? null : part.minStart;
    d.presentMinStart = starts.length ? Math.min(...starts) : null;
    const stated = present.filter((m) => { const s = wlTime(m.raw.time?.start), e = wlTime(m.raw.time?.end); return e && !(s && e - s >= 55 * MIN && e - s <= 65 * MIN); });
    d.displayUntil = stated.length ? Math.max(...stated.map((m) => wlTime(m.raw.time.end))) : null;
    d.fieldEnd = d.displayUntil;
    d.defaultLife = present.length - stated.length;
    const maxEnd = Math.max(0, ...present.map((m) => wlTime(m.raw.time?.end) ?? 0));
    // the stated period for long-running (section 2.5): the earliest start ever seen to the latest present end
    d.periodMs = maxEnd && d.statedStart ? maxEnd - d.statedStart : 0;
    // the duration branch of the category measures this sighting only: earliest start to latest end of the present
    // copies, so that copies re-stamped for hours never add up to planned works; a demonstration stays DISRUPTION
    d.sightingMs = maxEnd && d.presentMinStart ? maxEnd - d.presentMinStart : 0;
    d.cause = causeFromDisplay(d.norm);
    d.byWord = PLANNED_CAUSE.test(d.causeText) || PLANNED_NOTICE.test(d.norm);
    d.byDuration = d.cause !== 'DEMONSTRATION' && d.sightingMs >= 12 * HOUR;
    d.category = d.byWord || d.byDuration ? 'WORKS' : 'DISRUPTION';
    Object.assign(d, effectOf(d.norm, d.category));
    const bm = /\bbis (\d{1,2})[:.](\d{2}) Uhr/.exec(d.norm);
    d.exp = bm ? { kind: 'AT', at: clockOn(d.statedStart, +bm[1], +bm[2]), precision: 'MINUTE', from: 'text', raw: bm[0] }
      : { kind: 'UNKNOWN', at: null, precision: null, from: null, raw: null };
  } else if (part.ptype === 'DEVICE') {
    const r = present[0].raw;
    d.live = true; d.kind = part.ref.kind;
    d.station = r.attributes?.station ?? r.title ?? null;
    d.title = r.title; d.body = r.description; d.reason = r.attributes?.reason ?? '';
    d.deviceId = r.elevatorId ?? null;
    d.lines = (r.relatedLines || []).filter((n) => /^(U[1-6]|\d{1,3}[AB]?|[DO]|N\d{1,2}|WLB)$/.test(n)).map((n) => ({ id: null, name: n, type: null }));
    d.stops = [...new Set(r.relatedStops || [])].sort((a, b) => a - b);
    d.window = r.attributes?.ausVon ? { from: r.attributes.ausVon, to: r.attributes.ausBis } : null;
    d.category = 'FACILITY'; d.effect = 'ACCESSIBILITY_ISSUE'; d.severity = 'INFO'; d.rule = 'facility'; d.row = 50;
    d.cause = causeFromWord(d.reason);
    // the source's own cause field of a device, untouched (section 1: causeRaw)
    d.causeRaw = r.attributes?.reason != null ? { reason: r.attributes.reason } : null;
    d.headRawId = present[0].rawId;
    const dm = /bis (\d{1,2})\.(\d{1,2})\.(\d{4})/.exec(d.reason), ym = /bis (20\d{2})/.exec(d.reason);
    // 23:59 local time of that day (summer time included)
    d.exp = dm ? { kind: 'AT', at: viennaLocal(+dm[3], +dm[2] - 1, +dm[1], 23, 59), precision: 'DAY', from: 'text', raw: dm[0] }
      : ym ? { kind: 'AT', at: viennaLocal(+ym[1], 11, 31, 23, 59), precision: 'YEAR', from: 'text', raw: ym[0] }
        : { kind: 'UNKNOWN', at: null, precision: null, from: null, raw: null };
    d.fieldEnd = null;
    d.construction = /bauarbeiten|erneuerung/i.test(d.reason);
  } else { // HIM
    const r = present[0].raw;
    d.live = true;
    d.title = r.head ?? null; d.body = r.text ?? null;
    d.textHash = sha(N1(stripTags(r.head)) + '\n' + N1(stripTags(r.text))).slice(0, 16);
    d.scope = himScope(r);
    const comp = r.comp || '';
    const flat = (stripTags(r.head) + ' ' + stripTags(r.text));
    d.kind = /personenlift|aufzug|\blift\b/i.test(r.head || '') ? 'LIFT' : /rolltreppe|fahrtreppe/i.test(r.head || '') ? 'ESCALATOR' : 'RAIL';
    d.category = /BAU/.test(comp) ? 'WORKS' : d.kind !== 'RAIL' ? 'FACILITY' : 'DISRUPTION';
    d.compUnknown = !/BAU|ADHOC/.test(comp);
    if (d.category === 'FACILITY') Object.assign(d, { effect: 'ACCESSIBILITY_ISSUE', severity: 'INFO', rule: 'facility', row: 50 });
    else Object.assign(d, effectOf(flat, d.category));
    d.cause = d.category === 'WORKS' ? 'CONSTRUCTION' : d.category === 'FACILITY' ? 'TECHNICAL_PROBLEM' : 'UNKNOWN_CAUSE';
    d.causeRaw = { comp, cat: r.cats, prio: r.prio };
    d.statedStart = himTime(r.sDate, r.sTime); d.periodEnd = himTime(r.eDate, r.eTime);
    d.fieldEnd = d.periodEnd; // eDate + eTime as stated, also when the text says no end can be given
    d.period = [r.sDate, r.sTime, r.eDate, r.eTime, r.sDaily, r.eDaily].join(' ');
    d.periodMs = d.periodEnd && d.statedStart ? d.periodEnd - d.statedStart : 0;
    const pubs = (r.pubChL || []).map((p) => himTime(p.fDate, p.fTime)).filter(Boolean);
    part.minPub = Math.min(part.minPub ?? Infinity, ...pubs);
    // earliest publication ever observed; without one the first modification time that was seen
    d.sourceCreated = part.minPub === Infinity ? (d.sourceCreated ?? himTime(r.lModDate, r.lModTime)) : part.minPub;
    d.stations = himLocations(r).map((l) => ({ extId: l.extId, inVienna: inBox(l.crd) }));
    d.scopeSig = [r.fLoc?.extId ?? '', r.tLoc?.extId ?? '', d.scope].join('|');
    const om = OPEN_WORDS.exec(flat);
    d.exp = om ? { kind: 'NOT_FORESEEABLE', at: null, precision: null, from: 'text', raw: null }
      : d.periodEnd ? { kind: 'AT', at: d.periodEnd, precision: 'MINUTE', from: 'field:eDate+eTime', raw: `${r.eDate} ${r.eTime}` }
        : { kind: 'UNKNOWN', at: null, precision: null, from: null, raw: null };
    d.lines = []; d.stops = [];
    d.act = r.act;
    d.headRawId = present[0].rawId;
  }
  d.copies = present.length; // copies present in the last poll that saw the part
  return d;
}
const cmpStr = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
// the text of a part as the timeline keeps it (section 1: Part.text)
function partText(part) {
  const d = part.d;
  if (part.ptype === 'DISPLAY') return { title: null, body: d.text ?? null, headRawId: d.headRawId };
  if (part.ptype === 'DEVICE') return { title: d.station ?? null, body: d.body ?? null, headRawId: d.headRawId };
  return { title: d.title ?? null, body: d.body ?? null, headRawId: d.headRawId };
}
// timeline entries of a new part, kept until it has an incident
function flushPending(part) {
  if (part.pendingTimeline && part.incident) { part.incident.timeline.push(...part.pendingTimeline); part.pendingTimeline = null; }
}
// true when the only difference of two LINES values is that "#<lineId>" labels got their names from the line table
function onlyNamesLearned(before, after) {
  if (before == null || after == null) return false;
  const a = String(before).split(',').filter(Boolean), b = String(after).split(',').filter(Boolean);
  const gone = a.filter((x) => !b.includes(x)), came = b.filter((x) => !a.includes(x));
  return gone.length > 0 && gone.every((x) => /^#\d+$/.test(x)) && came.length === gone.length;
}
// a scalar JSON value as text; objects, arrays and null give null
const scalarText = (v) => (v == null || typeof v === 'object' ? null : String(v));
// names of the fields that differ, nested objects as dotted paths, sorted
function changedFields(a, b, prefix, out) {
  const isObj = (v) => v != null && typeof v === 'object' && !Array.isArray(v);
  for (const k of [...new Set([...Object.keys(a), ...Object.keys(b)])].sort(cmpStr)) {
    const x = a[k], y = b[k];
    if (isObj(x) && isObj(y)) changedFields(x, y, prefix + k + '.', out);
    else if ((x === undefined) !== (y === undefined) || canon(x ?? null) !== canon(y ?? null)) out.push(prefix + k);
  }
  return out;
}
// the clock time h:m on the local day of base; the next day if that lies more than an hour before base
function clockOn(base, h, m) {
  if (!base) return null;
  const [y, mo, d] = viennaDay(base);
  const at = viennaLocal(y, mo, d, h, m);
  return at < base - HOUR ? viennaLocal(y, mo, d + 1, h, m) : at;
}

// ---------- the reducer ----------
export class Engine {
  constructor(opts = {}) {
    this.opts = opts;
    this.src = {};
    this.parts = []; this.openByKey = new Map(); this.endedByKey = new Map();
    this.incidents = []; this.events = []; this.links = []; this.log = []; this.polls = []; this.payload = new Map();
    this.lineTable = new Map(); this.anomalies = [];
  }
  srcState(s) { return this.src[s] ?? (this.src[s] = { seeded: false, lastOkAt: null, prev: new Map(), prevCounts: {}, holds: {}, fails: 0, down: false }); }

  apply(poll) {
    const st = this.srcState(poll.source);
    const pollId = this.polls.length + 1;
    const row = { id: pollId, source: poll.source, at: poll.at, outcome: poll.outcome, why: poll.why || '', itemCount: poll.items?.length ?? null, changed: false };
    this.polls.push(row);
    if (poll.outcome === 'SKIPPED' || poll.outcome === 'CANCELLED') return [];
    const out = [];
    const emit = (e) => { const ev = { seq: this.events.length + 1, at: poll.at, pollId, source: poll.source, ...e }; this.events.push(ev); out.push(ev); return ev; };
    if (poll.outcome !== 'OK') {
      st.fails++;
      if (st.fails === C.DOWN_FAILS && !st.down) { st.down = true; emit({ type: 'SOURCE_DOWN', audience: 'SYSTEM', why: poll.why, fails: st.fails }); }
      return out;
    }
    st.fails = 0;
    if (st.down) { st.down = false; emit({ type: 'SOURCE_BACK', audience: 'SYSTEM' }); }
    const t = poll.at, S = poll.source;
    const baseline = !st.seeded;
    const catchUp = st.lastOkAt != null && t - st.lastOkAt > C.CATCH_UP_MS;
    const prevOk = st.lastOkAt;

    // guard G1: a category that suddenly delivers nothing is held
    const counts = {};
    for (const it of poll.items) counts[it.category] = (counts[it.category] || 0) + 1;
    const held = new Set();
    for (const [cat, n] of Object.entries(st.prevCounts)) {
      if (!counts[cat] && n >= C.GUARD_MIN) {
        st.holds[cat] = (st.holds[cat] || 0) + 1;
        if (st.holds[cat] <= C.GUARD_HOLD) held.add(cat);
      }
    }
    for (const cat of Object.keys(counts)) st.holds[cat] = 0;
    if (held.size) { row.outcome = 'PARTIAL'; row.why = 'held:' + [...held].sort().join(','); }
    if (poll.capped) { row.outcome = 'PARTIAL'; row.why = 'cap'; }

    // log: appeared / changed / gone against the previous successful poll
    const prevBefore = st.prev; // the items of the previous successful poll (held and capped items carried over)
    const now = new Map(poll.items.map((it) => [it.rawId, it]));
    for (const it of poll.items) {
      const p = st.prev.get(it.rawId);
      if (!p) this.logRow(pollId, S, it.rawId, 'APPEARED', it);
      else if (p.hash !== it.hash) this.logRow(pollId, S, it.rawId, 'CHANGED', it);
      else if (poll.capped) this.logRow(pollId, S, it.rawId, 'SEEN', it);
    }
    const nextPrev = new Map(now);
    for (const [id, p] of st.prev) {
      if (now.has(id)) continue;
      if (held.has(p.category) || poll.capped) { nextPrev.set(id, p); continue; }
      this.logRow(pollId, S, id, 'GONE', null);
    }
    row.changed = this.log.some((l) => l.pollId === pollId && l.change !== 'SEEN');
    st.prev = new Map([...nextPrev].map(([id, it]) => [id, { hash: it.hash, category: it.category, raw: it.raw }]));
    for (const cat of new Set([...Object.keys(counts), ...Object.keys(st.prevCounts)])) if (!held.has(cat) && !poll.capped) st.prevCounts[cat] = counts[cat] || 0;

    // learn line id -> name
    for (const it of poll.items) {
      for (const x of it.raw.relatedLinesDetails || []) if (x.lineId && x.lineName) this.lineTable.set(x.lineId, x.lineName);
      const m = /^R\d+-(\d+)$/.exec(it.rawId);
      if (m && +m[1] && it.raw.relatedLines?.[0]) this.lineTable.set(+m[1], it.raw.relatedLines[0]);
    }

    // group present items by part key
    const groups = new Map();
    for (const it of poll.items) {
      const ref = partRef(it);
      if (ref.anomaly) this.anomalies.push({ pollId, rawId: it.rawId, code: ref.anomaly });
      (groups.get(ref.key) ?? groups.set(ref.key, { ref, items: [] }).get(ref.key)).items.push({ it, ref });
    }
    const touched = new Set();          // incidents whose derived state must be recomputed
    const justEnded = [];
    const changedItems = [];            // known items of open parts whose content changed (not display copies)
    // the member rows of the items listed in this poll; returns the timeline entries of control-centre items seen for the first time
    const updateMembers = (part, g) => {
      for (const m of part.members.values()) m.present = false;
      const entries = [];
      for (const { it, ref } of g.items) {
        const known = part.members.get(it.rawId);
        const m = known ?? { rawId: it.rawId, role: ref.role, n: ref.n, firstSeen: t };
        // a control-centre item seen for the first time, with its text as it was
        if (!known && part.ptype === 'MESSAGE') entries.push({ at: t, type: ref.role, rawId: it.rawId, n: ref.n, sourceAt: wlTime(it.raw.time?.created), text: { title: it.raw.title ?? null, body: it.raw.description ?? null, headRawId: it.rawId } });
        else if (known && part.open && part.d && part.ptype !== 'DISPLAY') {
          const p = prevBefore.get(it.rawId);
          if (p && p.hash !== it.hash) changedItems.push({ part, before: p.raw, now: it.raw, rawId: it.rawId });
        }
        Object.assign(m, { present: true, lastSeen: t, hash: it.hash, raw: it.raw, role: ref.role, n: ref.n });
        part.members.set(it.rawId, m);
      }
      entries.sort((a, b) => a.n - b.n || cmpStr(a.rawId, b.rawId));
      return entries;
    };
    // timeline entries of new members go to the incident, or wait with the part until it has one
    const addEntries = (part, entries) => {
      if (part.incident) part.incident.timeline.push(...entries);
      else if (entries.length) (part.pendingTimeline ??= []).push(...entries);
    };
    const setMembers = (part, g) => {
      const entries = updateMembers(part, g);
      part.presentNow = true; part.lastSeen = t; part.miss = 0; part.firstAbsent = null;
      describePart(part, t, this.lineTable, prevBefore);
      addEntries(part, entries);
    };
    // a message whose listed members are all "resolved" while a member that was live at its last sighting is not listed:
    // that member is merely absent, so the part is held over like any absent part instead of ending by source status
    const liveMemberMissing = (part, g) => {
      if (g.items.some(({ it }) => it.raw.status !== 'resolved')) return false;
      const listed = new Set(g.items.map(({ it }) => it.rawId));
      const wereLive = part.d.liveMembers?.length ? part.d.liveMembers : [part.d.headRawId];
      return wereLive.some((id) => !listed.has(id));
    };
    // members in `listed` are listed although the part counts as absent; they keep their present mark
    const endPart = (part, evidence, extra = {}, listed = new Set()) => {
      part.open = false; part.presentNow = false;
      if (evidence !== 'SOURCE_STATUS') for (const m of part.members.values()) m.present = listed.has(m.rawId);
      part.end = { at: t, evidence, lastSeen: part.lastSeen, firstAbsent: part.firstAbsent, ...extra };
      this.openByKey.delete(part.key); this.endedByKey.set(part.key, part);
      part.incident?.timeline.push({ at: t, type: 'PART_ENDED', part: part.key, evidence });
      justEnded.push(part); touched.add(part.incident);
    };
    // step 3 for a part that is absent in this poll: held over at the first absence, ended at the second
    const absent = (part, listed = new Set()) => {
      part.presentNow = false;
      for (const m of part.members.values()) m.present = listed.has(m.rawId);
      part.miss++;
      if (part.miss === 1) part.firstAbsent = t;
      if (part.miss >= C.ABSENT_POLLS) {
        // the end the source stated in a field: time.end of an active message, displayUntil, eDate + eTime
        const stated = part.d.fieldEnd ?? null;
        endPart(part, stated && stated <= part.firstAbsent ? 'ABSENT_AFTER_STATED_END' : 'ABSENT_2', { statedEnd: stated ?? null }, listed);
      }
      touched.add(part.incident);
    };

    // 1. parts that are open
    for (const part of this.parts.filter((p) => p.open && p.source === S)) {
      const g = groups.get(part.key);
      const wasLive = part.d?.live;
      if (g) {
        if (part.ptype === 'DISPLAY' && part.d.category === 'DISRUPTION') {
          const starts = g.items.map(({ it }) => wlTime(it.raw.time?.start)).filter(Boolean);
          if (starts.length === g.items.length && starts.every((s) => s > part.lastSeen + C.GAP_SPLIT_MS)) {
            endPart(part, 'GAP_SUPERSEDED', { firstAbsent: Math.min(...starts) });
            continue; // the group falls through to "new part"
          }
        }
        if (part.ptype === 'MESSAGE' && wasLive && liveMemberMissing(part, g)) {
          // only resolved members are listed and a live one is missing: an absence, not an explicit end;
          // the facts stay those of the last sighting, the listed members refresh their rows
          groups.delete(part.key);
          addEntries(part, updateMembers(part, g));
          absent(part, new Set(g.items.map(({ it }) => it.rawId)));
          continue;
        }
        setMembers(part, g); groups.delete(part.key); touched.add(part.incident);
        if (part.ptype === 'MESSAGE' && !part.d.live) {
          // explicit end: every member that was live is listed, and every listed member is "resolved"
          if (wasLive) endPart(part, 'SOURCE_STATUS', { statedEnd: part.d.statedEnd });
          else { part.open = false; this.openByKey.delete(part.key); this.endedByKey.set(part.key, part); }
        }
      } else if (held.has(part.category) || poll.capped) {
        part.presentNow = false;
      } else {
        absent(part);
      }
    }

    // members of ended parts that are no longer listed lose their present mark
    if (!poll.capped) {
      for (const part of this.parts) {
        if (part.open || part.source !== S || held.has(part.category) || groups.has(part.key)) continue;
        if (part.end?.at === t || ![...part.members.values()].some((m) => m.present)) continue;
        for (const m of part.members.values()) m.present = false;
      }
    }

    // 2. keys without an open part: lingering, reopen, or new
    const order = { MESSAGE: 0, HIM: 1, DISPLAY: 2, DEVICE: 3 };
    const fresh = [...groups.values()].sort((a, b) => order[a.ref.ptype] - order[b.ref.ptype] || (a.ref.key < b.ref.key ? -1 : 1));
    const created = [];
    for (const g of fresh) {
      const old = this.endedByKey.get(g.ref.key);
      const allResolved = g.ref.ptype === 'MESSAGE' && g.items.every(({ it }) => it.raw.status === 'resolved');
      if (old) {
        const window = (old.ptype === 'MESSAGE' || old.ptype === 'HIM') ? C.REOPEN_ID_MS : C.REOPEN_TEXT_MS;
        const since = old.end?.firstAbsent ?? old.end?.at ?? old.lastSeen;
        const canReturn = old.end?.evidence !== 'GAP_SUPERSEDED' && t - since <= window;
        if (allResolved && (canReturn || [...old.members.values()].some((m) => m.present))) {
          // a resolved message that stays listed, or comes back resolved, only refreshes its member rows
          for (const m of old.members.values()) m.present = false;
          for (const { it, ref } of g.items) { const m = old.members.get(it.rawId) ?? { rawId: it.rawId, role: ref.role, n: ref.n, firstSeen: t }; Object.assign(m, { present: true, lastSeen: t, hash: it.hash, raw: it.raw }); old.members.set(it.rawId, m); }
          continue;
        }
        if (!allResolved && canReturn) {
          old.open = true; old.end = null; this.endedByKey.delete(old.key); this.openByKey.set(old.key, old);
          setMembers(old, g); old.reopenedAt = t; touched.add(old.incident); old.incident.timeline.push({ at: t, type: 'PART_BACK', part: old.key });
          continue;
        }
        // later it is a new episode of the key
        for (const m of old.members.values()) m.present = false;
      }
      // a resolved message already over when we started, or listed before without ever being seen active: nothing
      if (allResolved && (baseline || g.items.every(({ it }) => prevBefore.has(it.rawId)))) continue;
      const part = { id: this.parts.length + 1, key: g.ref.key, ref: g.ref, ptype: g.ref.ptype, source: S, category: g.items[0].it.category,
        members: new Map(), stopsEver: new Set(), open: true, miss: 0, firstSeen: t, incident: null, baseline };
      setMembers(part, g);
      if (allResolved) {
        part.open = false; part.missed = true; part.end = { at: t, evidence: 'SOURCE_STATUS', lastSeen: t, firstAbsent: null, statedEnd: part.d.statedEnd };
        this.endedByKey.set(part.key, part);
      } else this.openByKey.set(part.key, part);
      this.parts.push(part); created.push(part);
    }
    // link new parts: messages first, then display texts, then devices
    for (const part of created) {
      const inc = this.attach(part, t, pollId) ?? this.found(part, t, pollId, { baseline, catchUp, prevOk });
      touched.add(inc);
    }

    // 3-5. derive, compare, end, emit
    for (const p of this.parts) if (p.pendingTimeline && p.incident) { p.incident.timeline.push(...p.pendingTimeline); p.pendingTimeline = null; }
    const list = [...touched].filter(Boolean).sort((a, b) => (a.id < b.id ? -1 : 1));
    const pending = [];
    for (const inc of list) {
      const before = inc.facets, wasResolved = inc.status === 'RESOLVED', isNew = inc.createdPoll === pollId;
      const live = inc.parts.filter((p) => p.open && (p.presentNow ? p.d.live : true));
      if (!live.length) {
        if (!wasResolved) {
          const fin = inc.parts.filter((p) => p.end && p.end.at === t);
          const rank = ['SOURCE_STATUS', 'ABSENT_AFTER_STATED_END', 'GAP_SUPERSEDED', 'ABSENT_2'];
          const evidence = rank.find((r) => fin.some((p) => p.end.evidence === r)) ?? 'ABSENT_2';
          // stated end and first absence come from the parts that carry this evidence
          const withEv = fin.filter((p) => p.end.evidence === evidence);
          const fa = withEv.map((p) => p.end.firstAbsent).filter(Boolean), se = withEv.map((p) => p.end.statedEnd).filter(Boolean);
          inc.status = 'RESOLVED';
          inc.end = { confirmedAt: t, evidence, lastSeen: Math.max(...inc.parts.map((p) => p.lastSeen)),
            firstAbsent: fa.length ? Math.max(...fa) : null, statedEnd: se.length ? Math.max(...se) : null };
          if (isNew && inc.parts.every((p) => p.missed)) pending.push({ inc, type: 'MISSED' });
          else if (isNew && baseline) { /* nothing */ } else pending.push({ inc, type: 'ENDED' });
        }
        continue;
      }
      this.derive(inc, live, t);
      if (isNew) { if (!baseline) pending.push({ inc, type: 'NEW' }); continue; }
      if (wasResolved) { inc.end = null; pending.push({ inc, type: 'REOPENED' }); continue; }
      const diff = Object.keys(inc.facets).filter((k) => before && before[k] !== inc.facets[k] && !(k === 'TEXT' && (before[k] == null || inc.facets[k] == null))
        && !(k === 'EXPECTED_END' && inc.facets[k] === 'UNKNOWN') && !(k === 'LINES' && onlyNamesLearned(before[k], inc.facets[k])));
      if (diff.length) pending.push({ inc, type: 'UPDATED', facets: diff, from: Object.fromEntries(diff.map((k) => [k, before[k]])), to: Object.fromEntries(diff.map((k) => [k, inc.facets[k]])) });
      if (inc.prevStatus === 'PLANNED' && inc.status === 'ACTIVE') pending.push({ inc, type: 'STARTED' });
    }
    // changes of known items that are not news: a changed text is kept as TEXT_CHANGED; when the incident
    // writes no event in this poll the names of the changed fields are kept as SILENT_CHANGE
    const withEvent = new Set(pending.map((p) => p.inc));
    for (const ch of changedItems.sort((a, b) => cmpStr(a.rawId, b.rawId))) {
      const inc = ch.part.incident;
      if (!inc) continue;
      const [tk, bk] = ch.part.ptype === 'HIM' ? ['head', 'text'] : ['title', 'description'];
      const same = (k) => (ch.before[k] === undefined) === (ch.now[k] === undefined) && canon(ch.before[k] ?? null) === canon(ch.now[k] ?? null);
      if (ch.part.ptype !== 'DEVICE' && (!same(tk) || !same(bk))) {
        inc.timeline.push({ at: t, type: 'TEXT_CHANGED', rawId: ch.rawId, part: ch.part.key, text: { title: scalarText(ch.now[tk]), body: scalarText(ch.now[bk]), headRawId: ch.rawId } });
      }
      if (!withEvent.has(inc)) {
        const fields = changedFields(ch.before, ch.now, '', []);
        if (fields.length) inc.timeline.push({ at: t, type: 'SILENT_CHANGE', rawId: ch.rawId, part: ch.part.key, facets: fields });
      }
    }
    const typeOrder = ['STARTED', 'UPDATED', 'REOPENED', 'NEW', 'MISSED', 'ENDED'];
    const kindOrder = ['LINE', 'RAIL', 'STOP', 'LIFT', 'ESCALATOR'];
    pending.sort((a, b) => typeOrder.indexOf(a.type) - typeOrder.indexOf(b.type) || kindOrder.indexOf(a.inc.kind) - kindOrder.indexOf(b.inc.kind) || (a.inc.id < b.inc.id ? -1 : 1));
    for (const p of pending) {
      const inc = p.inc;
      const hidden = inc.scope === 'ELSEWHERE';
      const audience = hidden ? 'HIDDEN' : inc.category === 'DISRUPTION' && p.type !== 'MISSED' && p.type !== 'STARTED' ? 'MAIN'
        : inc.category === 'WORKS' && inc.longRunning && inc.scope === 'LOCAL' && ['NEW', 'ENDED', 'REOPENED'].includes(p.type) ? 'MAIN' : 'QUIET';
      const cu = p.type === 'ENDED' ? (inc.end.firstAbsent ?? inc.end.confirmedAt) - inc.end.lastSeen > C.CATCH_UP_MS : catchUp && ['NEW', 'REOPENED', 'MISSED'].includes(p.type);
      let wouldNotify = false;
      if (p.type === 'NEW' || p.type === 'REOPENED') { wouldNotify = inc.category === 'DISRUPTION' && audience === 'MAIN' && (!cu || inc.severity === 'SEVERE'); if (wouldNotify) inc.announced = true; }
      else if (p.type === 'UPDATED') wouldNotify = !!inc.announced && (p.facets.includes('SEVERITY') && SEV[p.to.SEVERITY] > SEV[p.from.SEVERITY] || (p.facets.includes('EFFECT') && p.to.EFFECT === 'NO_SERVICE'));
      else if (p.type === 'ENDED') { wouldNotify = !!inc.announced; inc.announced = false; }
      emit({ type: p.type, incidentId: inc.id, kind: inc.kind, category: inc.category, severity: inc.severity, audience, catchUp: cu, wouldNotify, notifiedAt: null,
        title: inc.title, lines: inc.lines.map((l) => l.name),
        ...(p.type === 'UPDATED' ? { facets: p.facets, from: p.from, to: p.to } : {}),
        ...(p.type === 'ENDED' ? { evidence: inc.end.evidence, endedBetween: [inc.end.lastSeen, inc.end.firstAbsent ?? inc.end.confirmedAt], statedEnd: inc.end.statedEnd } : {}),
        ...(p.type === 'NEW' ? { lagMs: inc.times.sourceCreated ? t - inc.times.sourceCreated : null, pollGapMs: prevOk ? t - prevOk : null } : {}),
        ...(p.type === 'MISSED' ? { statedEnd: inc.end.statedEnd } : {}) });
      inc.timeline.push({ at: t, type: 'EVENT:' + p.type, facets: p.facets ?? null });
    }
    if (baseline) {
      st.seeded = true;
      const mine = this.incidents.filter((i) => i.source === S && i.createdPoll === pollId);
      emit({ type: 'BASELINE', audience: 'SYSTEM', incidents: mine.length, rawItems: poll.items.length });
    }
    st.lastOkAt = t;
    return out;
  }

  logRow(pollId, source, rawId, change, it) {
    this.log.push({ pollId, source, rawId, change, contentHash: it?.hash ?? null });
    if (it) this.payload.set(it.hash, { category: it.category, raw: it.raw, source });
  }

  // a new part joins an existing incident, or returns null
  attach(part, t, pollId) {
    // an incident whose part reopened in this poll is open again, although its status is derived only after linking
    const open = this.incidents.filter((i) => i.source === part.source && (i.status !== 'RESOLVED' || i.parts.some((p) => p.open)));
    const liveParts = (i, ptype) => i.parts.filter((p) => p !== part && p.open && p.presentNow && p.ptype === ptype && (ptype !== 'MESSAGE' || p.d.live));
    // a live message part in the sense of section 3.2 step 6: open, and present and live or held over one absence
    const hasLiveMessage = (i) => i.parts.some((p) => p !== part && p.open && p.ptype === 'MESSAGE' && p.d.live);
    const low = (s) => (s || '').toLowerCase();
    let hit = null;
    if (part.ptype === 'DISPLAY' && part.d.label) {
      const d = part.d, txt = low(d.norm);
      let by = 'reason';
      const named = open.filter((i) => liveParts(i, 'MESSAGE').some((m) => {
        const byReason = !!m.d.reasonName && txt.includes(low(m.d.reasonName));
        const byTitle = !!m.d.titleTail && txt.includes(low(m.d.titleTail));
        const ok = m.d.lines.some((l) => l.name === d.label) && (byReason || byTitle);
        if (ok) by = byReason ? 'reason' : 'title';
        return ok;
      }));
      if (named.length === 1) hit = { inc: named[0], rule: 'L1', evidence: { line: d.label, by } };
      if (!hit && !named.length && d.generic && d.category === 'DISRUPTION') {
        const any = open.filter((i) => i.category === 'DISRUPTION' && liveParts(i, 'MESSAGE').some((m) => m.d.lines.some((l) => l.name === d.label)));
        if (any.length === 1) hit = { inc: any[0], rule: 'L1g', evidence: { line: d.label, by: 'only_message_on_line' } };
      }
      if (!hit) {
        // a text that became absent in this very poll (first absence now) counts too, so that the source editing
        // its text does not write NEW and ENDED; not after a blind gap (last seen longer ago than the gap split)
        const sameText = (k) => k !== part && k.open && k.ptype === 'DISPLAY' && k.d.label === d.label && k.d.causeSlug === d.causeSlug;
        const absentNow = (k) => k.miss === 1 && k.firstAbsent === t && t - k.lastSeen <= C.GAP_SPLIT_MS;
        const same = open.filter((i) => i.parts.some((k) => sameText(k) && (k.presentNow || absentNow(k))));
        if (same.length === 1) {
          // the link row says why: the only matching text is the one that became absent in this poll
          const via = same[0].parts.some((k) => sameText(k) && k.presentNow) ? {} : { via: 'absent' };
          hit = { inc: same[0], rule: 'L2', evidence: { line: d.label, cause: d.causeSlug, ...via } };
        }
      }
    } else if (part.ptype === 'MESSAGE' && part.d.live) {
      const d = part.d, names = d.lines.map((l) => l.name);
      const cands = open.filter((i) => !hasLiveMessage(i) && liveParts(i, 'DISPLAY').some((k) => names.includes(k.d.label)
        && ((d.reasonName && low(k.d.norm).includes(low(d.reasonName))) || (d.titleTail && low(k.d.norm).includes(low(d.titleTail))) || (k.d.generic && k.d.category === 'DISRUPTION'))));
      if (cands.length === 1) hit = { inc: cands[0], rule: 'L3', evidence: { lines: names, reason: d.reasonName } };
    }
    if (!hit) return null;
    part.incident = hit.inc; hit.inc.parts.push(part);
    this.links.push({ pollId, part: part.key, incidentId: hit.inc.id, rule: hit.rule, evidence: hit.evidence });
    hit.inc.timeline.push({ at: t, type: 'PART_JOINED', part: part.key, rule: hit.rule, text: partText(part) });
    flushPending(part);
    return hit.inc;
  }

  found(part, t, pollId, ctx) {
    const stamp = new Date(t).toISOString().replace(/[-:]/g, '').slice(0, 15) + 'Z';
    // the kind is fixed when the incident is founded; category and scope are known at once, so that a generic
    // display text of the same poll can join a message that founded its incident in this poll (L1G)
    const d = part.d;
    const kind = part.ptype === 'MESSAGE' ? (d.lines.length ? 'LINE' : 'STOP') : part.ptype === 'DISPLAY' ? (d.label ? 'LINE' : 'STOP')
      : part.ptype === 'DEVICE' ? (d.kind ?? 'STOP') : (d.kind ?? 'RAIL');
    const inc = { id: `${part.key}@${stamp}`, key: part.key, source: part.source, operator: part.source === 'wl' ? 'WL' : 'OEBB', parts: [part], createdPoll: pollId,
      kind, category: d.category, scope: part.ptype === 'HIM' ? d.scope : 'LOCAL',
      status: 'ACTIVE', timeline: [{ at: t, type: 'FIRST_SEEN' }], facets: null, end: null, announced: false,
      firstSeenDetail: { kind: ctx.baseline ? 'BASELINE' : ctx.catchUp ? 'CATCH_UP' : 'LIVE', previousOkPoll: ctx.prevOk, pollGapMs: ctx.prevOk ? t - ctx.prevOk : null },
      times: { statedStart: null, sourceCreated: null, firstSeen: t, notified: null } };
    part.incident = inc; this.incidents.push(inc);
    this.links.push({ pollId, part: part.key, incidentId: inc.id, rule: 'FOUNDER', evidence: null });
    flushPending(part);
    if (part.missed) { this.derive(inc, [part], t); inc.status = 'ACTIVE'; }
    return inc;
  }

  derive(inc, live, t) {
    const msgs = live.filter((p) => p.ptype === 'MESSAGE').sort((a, b) => (a.key < b.key ? 1 : -1));
    const disp = live.filter((p) => p.ptype === 'DISPLAY').sort((a, b) => (a.key < b.key ? -1 : 1));
    const head = msgs[0] ?? live.find((p) => p.ptype === 'HIM' || p.ptype === 'DEVICE') ?? null;
    const anyMsg = inc.parts.filter((p) => p.ptype === 'MESSAGE').sort((a, b) => (a.key < b.key ? 1 : -1))[0];
    const top = live.slice().sort((a, b) => SEV[b.d.severity] - SEV[a.d.severity] || a.d.row - b.d.row || (a.key < b.key ? -1 : 1))[0];
    inc.prevStatus = inc.status;
    inc.severity = top.d.severity; inc.effect = top.d.effect; inc.effectRule = top.d.rule;
    const lineMap = new Map();
    for (const p of msgs) for (const l of p.d.lines) lineMap.set(l.name, l);
    for (const p of disp) if (p.d.label && !lineMap.has(p.d.label)) lineMap.set(p.d.label, { id: p.d.lineId || null, name: p.d.label, type: null });
    for (const p of live) if (p.ptype === 'DEVICE') for (const l of p.d.lines) lineMap.set(l.name, l);
    inc.lines = [...lineMap.values()].sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
    inc.stops = [...new Set(live.flatMap((p) => p.d.stops || []))].sort((a, b) => a - b);
    inc.stations = head?.ptype === 'HIM' ? head.d.stations : [];
    const f = inc.parts[0];
    inc.category = msgs.length ? (msgs.every((p) => p.d.category === 'WORKS') ? 'WORKS' : 'DISRUPTION')
      : head ? head.d.category : (disp.every((p) => p.d.category === 'WORKS') ? 'WORKS' : 'DISRUPTION');
    inc.scope = head?.ptype === 'HIM' ? head.d.scope : 'LOCAL';
    inc.cause = (msgs[0] ?? head ?? disp[0]).d.cause;
    inc.causeRaw = (msgs[0] ?? head)?.d.causeRaw ?? null;
    inc.title = msgs[0]?.d.title ?? (head ? head.d.title : (anyMsg?.d.title ?? (disp[0].d.label ? `${inc.lines.map((l) => l.name).join(', ')}: ${disp[0].d.causeText}` : disp[0].d.norm.split('\n')[0])));
    inc.text = msgs[0] ? { title: msgs[0].d.title, body: msgs[0].d.body, headRawId: msgs[0].d.headRawId }
      : head ? { title: head.d.title, body: head.d.body, headRawId: [...head.members.keys()][0] } : { title: null, body: disp[0].d.text, headRawId: [...disp[0].members.keys()].sort()[0] };
    inc.followUp = Math.max(0, ...inc.parts.filter((p) => p.ptype === 'MESSAGE').map((p) => p.d.followUp));
    // times
    // the start of the control-centre message; once the incident had a message its start stays when the message
    // leaves (like the title); without a message the earliest start ever seen on a display copy
    const hadMsg = inc.parts.some((p) => p.ptype === 'MESSAGE');
    const kept = inc.times.statedStart ?? null;
    const starts = [...live.map((p) => p.d.statedStart).filter(Boolean), ...(kept ? [kept] : [])];
    inc.times.statedStart = msgs[0]?.d.statedStart ?? head?.d.statedStart ?? (hadMsg ? kept : null) ?? (starts.length ? Math.min(...starts) : null);
    // ÖBB: the earliest publication ever observed; Wiener Linien: the root's time.created, never overwritten
    inc.times.sourceCreated = head?.ptype === 'HIM' ? (head.d.sourceCreated ?? inc.times.sourceCreated)
      : (inc.times.sourceCreated ?? msgs.map((p) => p.d.sourceCreated).find(Boolean) ?? null);
    inc.status = inc.times.statedStart && inc.times.statedStart > t + C.PLANNED_LEAD_MS ? 'PLANNED' : 'ACTIVE';
    // expected end
    const unknown = { kind: 'UNKNOWN', at: null, precision: null, from: null, raw: null };
    inc.expectedEnd = (msgs[0] && msgs[0].d.exp.kind !== 'UNKNOWN') ? msgs[0].d.exp : head && head.ptype !== 'MESSAGE' ? head.d.exp
      : (disp.map((p) => p.d.exp).filter((e) => e.kind === 'AT').sort((a, b) => b.at - a.at)[0] ?? unknown);
    const du = disp.map((p) => p.d.displayUntil).filter(Boolean);
    inc.displayUntil = du.length ? Math.max(...du) : null;
    // long-running
    const period = Math.max(0, ...live.map((p) => p.d.periodMs || 0));
    if (inc.category === 'FACILITY' && f.ptype === 'DEVICE') inc.longRunning = f.d.construction || (f.d.exp.kind === 'AT' && f.d.exp.at - inc.times.firstSeen >= C.LONG_RUNNING_MS);
    else inc.longRunning = inc.category !== 'DISRUPTION' && period >= C.LONG_RUNNING_MS;
    const expSig = inc.expectedEnd.kind + (inc.expectedEnd.at ? ':' + Math.floor(inc.expectedEnd.at / MIN) : '');
    // LINES and FOLLOW_UP apply to line incidents only (section 3.3)
    inc.facets = { TEXT: msgs[0]?.d.textHash ?? (head?.ptype === 'HIM' ? head.d.textHash : null), SEVERITY: inc.severity, EFFECT: inc.effect, EXPECTED_END: expSig,
      ...(inc.kind === 'LINE' ? { LINES: inc.lines.map((l) => l.name).join(','), FOLLOW_UP: inc.followUp } : {}), CATEGORY: inc.category,
      ...(head?.ptype === 'HIM' ? { PERIOD: head.d.period, SCOPE: head.d.scopeSig } : {}) };
    inc.liveParts = live.map((p) => p.key);
  }

  // projection of the whole state, used to compare a live run with its replay from the log
  snapshot() {
    return {
      events: this.events.map((e) => ({ ...e })),
      incidents: this.incidents.map((i) => ({ id: i.id, kind: i.kind, category: i.category, status: i.status, severity: i.severity, effect: i.effect, scope: i.scope,
        longRunning: i.longRunning, lines: i.lines?.map((l) => l.name), stops: i.stops, title: i.title, expectedEnd: i.expectedEnd, displayUntil: i.displayUntil, times: i.times,
        firstSeenDetail: i.firstSeenDetail, end: i.end, facets: i.facets, timeline: i.timeline,
        parts: i.parts.map((p) => ({ key: p.key, open: p.open, firstSeen: p.firstSeen, lastSeen: p.lastSeen, end: p.end ?? null,
          members: [...p.members.values()].map((m) => ({ rawId: m.rawId, role: m.role, n: m.n, firstSeen: m.firstSeen, lastSeen: m.lastSeen, present: m.present, hash: m.hash })).sort((a, b) => (a.rawId < b.rawId ? -1 : 1)) })) })),
      links: this.links,
    };
  }
}

// rebuild the per-poll item lists from the log alone and fold the reducer again
export function replay(engine) {
  const e2 = new Engine(engine.opts);
  const cur = {};
  for (const row of engine.polls) {
    const base = { source: row.source, at: row.at };
    if (!['OK', 'PARTIAL'].includes(row.outcome)) { e2.apply({ ...base, outcome: row.outcome, why: row.why }); continue; }
    const m = cur[row.source] ?? (cur[row.source] = new Map());
    for (const l of engine.log.filter((x) => x.pollId === row.id)) {
      if (l.change === 'GONE') m.delete(l.rawId);
      else if (l.change !== 'SEEN') { const p = engine.payload.get(l.contentHash); m.set(l.rawId, { source: row.source, rawId: l.rawId, category: p.category, hash: l.contentHash, raw: p.raw }); }
    }
    const heldCats = row.why.startsWith('held:') ? row.why.slice(5).split(',') : [];
    let items = [...m.values()].filter((it) => !heldCats.includes(it.category));
    if (row.why === 'cap') { const seen = new Set(engine.log.filter((x) => x.pollId === row.id).map((x) => x.rawId)); items = items.filter((it) => seen.has(it.rawId)); }
    e2.apply({ ...base, outcome: 'OK', items, capped: row.why === 'cap' });
  }
  return e2;
}
