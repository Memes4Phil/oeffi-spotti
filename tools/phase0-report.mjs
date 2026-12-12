// Phase 0 evidence report.
//
// Reads the evidence files pulled from the phone (JSON lines, one file per Vienna day,
// written by evidence/Evidence.kt in the Android app; the event keys are documented in its
// KDoc block) and answers the device questions of the watch-mode design: tick health, rate
// gate spacing, HTTP outcomes, alert latency, worker gaps, battery, process starts, alarm
// lateness and Doze.
//
// Usage:  node tools/phase0-report.mjs [folder-or-file] [--json] [--night 22-7]
//   folder-or-file  default .local/phase0/evidence (relative to the repository root)
//   --json          print the report as JSON instead of text
//   --night A-B     Vienna hours that count as overnight, default 22-7
//
// Exit code: 0 report printed, 1 report printed with at least one FAIL line,
// 2 input missing or unreadable. Reads local files only; no network.

import { readdir, readFile, stat } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const WL_MIN_GAP_MS = 15_000;
export const OEBB_MIN_GAP_MS = 60_000;
export const WORK_LONG_GAP_MS = 20 * 60_000;
export const WORK_VERY_LONG_GAP_MS = 2 * 3_600_000;
export const IDLE_STRETCH_MS = 2 * 3_600_000;
export const LATE_BINS = [
  ['under_1s', 1_000],
  ['1_to_5s', 5_000],
  ['5_to_30s', 30_000],
  ['over_30s', Infinity],
];

const ZONE = 'Europe/Vienna';
const KNOWN_EVENTS = new Set([
  'proc_start', 'proc_trig', 'reconcile', 'alarm_armed', 'alarm_fired', 'health', 'svc', 'tick',
  'http', 'change', 'raw', 'oebb_cfg', 'work', 'doze', 'err',
]);

// ApplicationStartInfo.START_REASON_* (API 35); the number is always printed as well.
const START_REASONS = [
  'alarm', 'backup', 'boot_complete', 'broadcast', 'content_provider', 'job', 'launcher',
  'launcher_recents', 'other', 'push', 'service', 'start_activity',
];
const BUCKETS = { 5: 'exempted', 10: 'active', 20: 'working_set', 30: 'frequent', 40: 'rare', 45: 'restricted', 50: 'never' };

// ---------------------------------------------------------------------------------------------
// Value helpers: every field may be missing or have the wrong type.

export function num(v) {
  if (typeof v === 'number') return Number.isFinite(v) ? v : null;
  if (typeof v === 'string' && v.trim() !== '' && Number.isFinite(Number(v))) return Number(v);
  return null;
}

export function bool(v) {
  if (v === true || v === 'true') return true;
  if (v === false || v === 'false') return false;
  return null;
}

export function str(v) {
  if (typeof v === 'string') return v;
  if (v === null || v === undefined) return null;
  if (typeof v === 'object') return null;
  return String(v);
}

function arr(v) {
  return Array.isArray(v) ? v : [];
}

function countInto(map, key) {
  const k = key ?? '(none)';
  map[k] = (map[k] ?? 0) + 1;
}

export function stats(values) {
  const v = values.filter((x) => typeof x === 'number' && Number.isFinite(x)).sort((a, b) => a - b);
  if (v.length === 0) return { n: 0, min: null, median: null, max: null };
  const mid = Math.floor(v.length / 2);
  const median = v.length % 2 ? v[mid] : (v[mid - 1] + v[mid]) / 2;
  return { n: v.length, min: v[0], median, max: v[v.length - 1] };
}

const viennaFmt = new Intl.DateTimeFormat('sv-SE', {
  timeZone: ZONE, year: 'numeric', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
});
const viennaHourFmt = new Intl.DateTimeFormat('en-GB', { timeZone: ZONE, hour: '2-digit', hourCycle: 'h23' });

export function fmtTime(ms) {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms <= 0) return '?';
  return viennaFmt.format(new Date(ms));
}

export function viennaHour(ms) {
  return Number(viennaHourFmt.format(new Date(ms))) % 24;
}

export function fmtMs(ms) {
  if (typeof ms !== 'number' || !Number.isFinite(ms)) return '?';
  const sign = ms < 0 ? '-' : '';
  const a = Math.abs(ms);
  if (a < 1_000) return `${sign}${Math.round(a)} ms`;
  if (a < 60_000) return `${sign}${(a / 1_000).toFixed(1)} s`;
  if (a < 3_600_000) {
    const m = Math.floor(a / 60_000);
    return `${sign}${m}m ${String(Math.round((a % 60_000) / 1_000)).padStart(2, '0')}s`;
  }
  const h = Math.floor(a / 3_600_000);
  return `${sign}${h}h ${String(Math.round((a % 3_600_000) / 60_000)).padStart(2, '0')}m`;
}

// ---------------------------------------------------------------------------------------------
// Parsing

/** Parses one file's text. Blank lines are ignored; lines that are not a JSON object count as bad. */
export function parseText(text, file = '(text)') {
  const records = [];
  let bad = 0;
  const lines = String(text).replace(/^﻿/, '').split(/\r?\n/);
  lines.forEach((line, i) => {
    if (line.trim() === '') return;
    let o;
    try {
      o = JSON.parse(line);
    } catch {
      bad++;
      return;
    }
    if (o === null || typeof o !== 'object' || Array.isArray(o)) {
      bad++;
      return;
    }
    records.push({ o, ev: str(o.ev) ?? '(none)', file, line: i + 1 });
  });
  return { records, bad };
}

/** Lists the evidence files of a folder in name order (evidence-YYYYMMDD.jsonl sorts by day). */
export async function listFiles(target) {
  const s = await stat(target);
  if (s.isFile()) return [target];
  const names = (await readdir(target)).filter((n) => n.toLowerCase().endsWith('.jsonl')).sort();
  return names.map((n) => path.join(target, n));
}

/**
 * Adds time bases. Within one boot `up` (elapsedRealtime) is the clock; each boot segment gets
 * one base = t - up of its first line, so `mono` = base + up keeps exact elapsed differences
 * inside a boot and falls back to the wall clock across boots. A boot segment changes when a
 * proc_start names another boot count or when `up` goes backwards.
 */
export function annotate(records) {
  let seg = -1;
  let base = null;
  let lastUp = null;
  let bootId = null;
  let proc = -1;
  records.forEach((r, idx) => {
    const t = num(r.o.t);
    const up = num(r.o.up);
    const boot = r.ev === 'proc_start' ? num(r.o.boot) : null;
    let fresh = seg < 0;
    if (!fresh && boot !== null && bootId !== null && boot !== bootId) fresh = true;
    if (!fresh && up !== null && lastUp !== null && up < lastUp) fresh = true;
    if (fresh) {
      seg++;
      base = null;
      bootId = null;
    }
    if (base === null && t !== null && up !== null) base = t - up;
    if (r.ev === 'proc_start') {
      proc++;
      if (boot !== null) bootId = boot;
    }
    if (up !== null) lastUp = up;
    Object.assign(r, { idx, t, up, seg, base, proc });
    r.mono = up !== null && base !== null ? base + up : t;
  });
  return records;
}

/** Converts an elapsedRealtime value of a line to the line's time base. */
function atUp(r, upValue) {
  const u = num(upValue);
  if (u === null || u <= 0 || r.base === null) return null;
  return r.base + u;
}

/** Converts an elapsedRealtime value of a line to wall-clock epoch ms (the KDoc formula). */
function wallAtUp(r, upValue) {
  const u = num(upValue);
  if (u === null || u <= 0 || r.t === null || r.up === null) return null;
  return r.t - (r.up - u);
}

// ---------------------------------------------------------------------------------------------
// Sessions

function holders(r) {
  return arr(r.o.hold).map(str).filter(Boolean);
}

/**
 * A watch session opens at the first `svc started` (or, if that line is missing, at a tick held by
 * `watch`) and closes at `svc stopped`, at the next `proc_start` (the process ended without
 * stopping) or at the end of the data. A sticky restart after a crash is a new session.
 */
export function splitSessions(records) {
  const sessions = [];
  let cur = null;
  for (const r of records) {
    const act = r.ev === 'svc' ? str(r.o.act) : null;
    if (r.ev === 'proc_start' && cur) {
      cur.endReason = 'process_ended';
      cur = null;
    }
    if (!cur && (act === 'started' || (r.ev === 'tick' && holders(r).includes('watch')))) {
      cur = { origin: act === 'started' ? (str(r.o.why) ?? 'unknown') : 'implicit', records: [], endReason: null };
      sessions.push(cur);
    }
    if (cur) cur.records.push(r);
    if (act === 'stopped' && cur) {
      cur.endReason = `stopped:${str(r.o.why) ?? '?'}`;
      cur = null;
    }
  }
  if (cur) cur.endReason = 'open_at_end_of_data';
  return sessions;
}

// ---------------------------------------------------------------------------------------------
// Measures over a list of records (one session or everything)

function lateBin(late) {
  for (const [name, limit] of LATE_BINS) if (late < limit) return name;
  return LATE_BINS[LATE_BINS.length - 1][0];
}

function emptyHist() {
  return Object.fromEntries(LATE_BINS.map(([n]) => [n, 0]));
}

function tickMeasures(ticks, sameRunOnly) {
  const hist = emptyHist();
  let missed = 0;
  let unknownLate = 0;
  const lates = [];
  let longest = null;
  for (let i = 0; i < ticks.length; i++) {
    const r = ticks[i];
    const late = num(r.o.late);
    if (late === null) unknownLate++;
    else {
      hist[lateBin(late)]++;
      lates.push(late);
    }
    missed += num(r.o.missed) ?? 0;
    if (i === 0) continue;
    const p = ticks[i - 1];
    if (sameRunOnly) {
      const sp = num(p.o.seq);
      const sc = num(r.o.seq);
      if (p.proc !== r.proc || sp === null || sc === null || sc <= sp) continue;
    }
    if (p.mono === null || r.mono === null) continue;
    const gap = r.mono - p.mono;
    if (!longest || gap > longest.ms) longest = { ms: gap, from: p.t, to: r.t };
  }
  return { count: ticks.length, lateHist: hist, lateUnknown: unknownLate, late: stats(lates), missed, longestGap: longest };
}

function httpTimes(r) {
  const st = atUp(r, r.o.st_up);
  let end = atUp(r, r.o.end_up);
  // No end stamp: the line was written after the call, so its own time is a safe late bound.
  if (end === null && st !== null) end = r.mono;
  return { st, end };
}

/** Minimum spacing between calls of one key; mode 'end' = end-to-start, 'start' = start-to-start. */
function spacing(records, key, mode, limitMs) {
  const calls = records.filter((r) => r.ev === 'http' && str(r.o.key) === key && str(r.o.out) !== 'skip');
  let prev = null;
  let min = null;
  let under = 0;
  let pairs = 0;
  let unmeasured = 0;
  const offenders = [];
  for (const r of calls) {
    const cur = httpTimes(r);
    if (cur.st === null) {
      unmeasured++;
      prev = null;
      continue;
    }
    if (prev) {
      const from = mode === 'end' ? prev.end : prev.st;
      const gap = cur.st - from;
      pairs++;
      const at = { ms: gap, prevAt: prev.t, at: r.t, prevOut: prev.out, out: str(r.o.out) };
      if (!min || gap < min.ms) min = at;
      if (gap < limitMs) {
        under++;
        if (offenders.length < 20) offenders.push(at);
      }
    }
    prev = { ...cur, t: r.t, out: str(r.o.out) };
  }
  return { key, mode: mode === 'end' ? 'end_to_start' : 'start_to_start', limitMs, calls: calls.length, pairs, unmeasured, min, under, offenders };
}

function httpOutcomes(records) {
  const out = {};
  for (const r of records) {
    if (r.ev !== 'http') continue;
    const key = str(r.o.key) ?? '(none)';
    const k = (out[key] ??= { total: 0, out: {}, why: {}, codes: {}, dur: [], wait: [] });
    k.total++;
    const o = str(r.o.out) ?? '(none)';
    countInto(k.out, o);
    const why = str(r.o.why);
    if (o !== 'ok' && why) countInto(k.why, `${o}:${why}`);
    const code = num(r.o.code);
    if (code) countInto(k.codes, String(code));
    if (o !== 'skip') {
      const d = num(r.o.dur);
      if (d !== null) k.dur.push(d);
      const w = num(r.o.wait);
      if (w !== null) k.wait.push(w);
    }
  }
  for (const k of Object.values(out)) {
    k.dur = stats(k.dur);
    k.wait = stats(k.wait);
  }
  return out;
}

const SRC_KEY = { wl: 'wl', oebb: 'oebb:HimSearch' };

/** Time from the end of the call whose answer held the change to the posted alert. */
function changeLatency(records) {
  const lastEnd = {};
  let seeds = 0;
  let changes = 0;
  let notified = 0;
  let notNotified = 0;
  let noCall = 0;
  const lat = [];
  for (const r of records) {
    if (r.ev === 'http' && str(r.o.out) !== 'skip') {
      const end = wallAtUp(r, r.o.end_up) ?? r.t;
      lastEnd[str(r.o.key) ?? ''] = end;
    }
    if (r.ev !== 'change') continue;
    if (bool(r.o.seed) === true) {
      seeds++;
      continue;
    }
    changes++;
    const at = num(r.o.notified_at) ?? 0;
    if (at <= 0) {
      notNotified++;
      continue;
    }
    notified++;
    const src = str(r.o.src) ?? '';
    const end = lastEnd[SRC_KEY[src] ?? src];
    if (end === undefined || end === null) noCall++;
    else lat.push(at - end);
  }
  return { seeds, changes, notified, notNotified, notifiedWithoutCall: noCall, latencyMs: stats(lat) };
}

function batteryBetween(a, b, anyCharging) {
  if (!a || !b || a === b) return null;
  const hours = a.mono !== null && b.mono !== null ? (b.mono - a.mono) / 3_600_000 : null;
  const p0 = num(a.o.batt);
  const p1 = num(b.o.batt);
  const u0 = num(a.o.uah);
  const u1 = num(b.o.uah);
  const dropPct = p0 !== null && p1 !== null ? p0 - p1 : null;
  const dropUah = u0 !== null && u1 !== null && u0 > 0 && u1 > 0 ? u0 - u1 : null;
  const perH = (v) => (v !== null && hours ? v / hours : null);
  return {
    from: a.t, to: b.t, hours,
    pctFrom: p0, pctTo: p1, dropPct, dropPctPerHour: perH(dropPct),
    uahFrom: u0, uahTo: u1, dropUah, dropMahPerHour: dropUah !== null && hours ? dropUah / 1000 / hours : null,
    // Charge counter drop relative to the counter at the start, scaled to percent: a finer
    // percent estimate than the integer battery level when the counter is reported.
    dropPctFromCounter: dropUah !== null && p0 ? (dropUah / u0) * p0 : null,
    dropPctFromCounterPerHour: dropUah !== null && p0 && hours ? ((dropUah / u0) * p0) / hours : null,
    charging: anyCharging,
  };
}

function batteryOf(ticks) {
  const withBatt = ticks.filter((r) => num(r.o.batt) !== null || num(r.o.uah) !== null);
  if (withBatt.length < 2) return null;
  const charging = withBatt.some((r) => bool(r.o.chg) === true);
  return batteryBetween(withBatt[0], withBatt[withBatt.length - 1], charging);
}

function dozeOf(ticks) {
  const group = () => ({ ticks: 0, late: [] });
  const g = { deep: group(), light: group(), awake: group(), unknown: group() };
  for (const r of ticks) {
    const deep = bool(r.o.idle);
    const light = bool(r.o.lidle);
    const name = deep === true ? 'deep' : light === true ? 'light' : deep === false || light === false ? 'awake' : 'unknown';
    g[name].ticks++;
    const late = num(r.o.late);
    if (late !== null) g[name].late.push(late);
  }
  const total = ticks.length;
  const out = {};
  for (const [name, v] of Object.entries(g)) {
    const hist = emptyHist();
    for (const l of v.late) hist[lateBin(l)]++;
    out[name] = { ticks: v.ticks, share: total ? v.ticks / total : null, late: stats(v.late), lateHist: hist };
  }
  out.screenOffTicks = ticks.filter((r) => bool(r.o.scr) === false).length;
  out.powerSaveTicks = ticks.filter((r) => bool(r.o.psave) === true).length;
  out.net = {};
  for (const r of ticks) countInto(out.net, str(r.o.net));
  return out;
}

export function measure(records, { sameRunOnly }) {
  const ticks = records.filter((r) => r.ev === 'tick');
  const first = records.find((r) => r.t !== null);
  const last = [...records].reverse().find((r) => r.t !== null);
  return {
    from: first?.t ?? null,
    to: last?.t ?? null,
    durationMs: first && last && first.mono !== null && last.mono !== null ? last.mono - first.mono : null,
    ticks: tickMeasures(ticks, sameRunOnly),
    spacing: {
      wl: spacing(records, 'wl', 'end', WL_MIN_GAP_MS),
      oebb: spacing(records, 'oebb:HimSearch', 'start', OEBB_MIN_GAP_MS),
    },
    http: httpOutcomes(records),
    changes: changeLatency(records),
    battery: batteryOf(ticks),
    doze: dozeOf(ticks),
  };
}

// ---------------------------------------------------------------------------------------------
// Overall-only measures

export function inNight(ms, night) {
  if (ms === null || ms === undefined) return false;
  const h = viennaHour(ms);
  return night.from <= night.to ? h >= night.from && h < night.to : h >= night.from || h < night.to;
}

function overlapsNight(from, to, night) {
  if (from === null || to === null) return false;
  for (let t = from; t <= to; t += 15 * 60_000) if (inNight(t, night)) return true;
  return inNight(to, night);
}

function workers(records, night) {
  const runs = records.filter((r) => r.ev === 'work');
  const all = [];
  const overnight = [];
  const acts = {};
  const buckets = {};
  let prev = null;
  for (const r of runs) {
    countInto(acts, str(r.o.act));
    const b = num(r.o.bucket);
    countInto(buckets, b === null ? null : `${b}${BUCKETS[b] ? ` ${BUCKETS[b]}` : ''}`);
    let gap = num(r.o.gap);
    if (gap === null || gap < 0) gap = prev && prev.mono !== null && r.mono !== null ? r.mono - prev.mono : null;
    prev = r;
    if (gap === null) continue;
    all.push(gap);
    if (inNight(r.t, night)) overnight.push(gap);
  }
  const sum = (g) => ({
    ...stats(g),
    over20min: g.filter((x) => x > WORK_LONG_GAP_MS).length,
    over2h: g.filter((x) => x > WORK_VERY_LONG_GAP_MS).length,
  });
  return { runs: runs.length, acts, buckets, gaps: sum(all), overnightGaps: sum(overnight) };
}

function idleStretches(records, night) {
  const ticks = records.filter((r) => r.ev === 'tick');
  const out = [];
  for (let i = 1; i < ticks.length; i++) {
    const a = ticks[i - 1];
    const b = ticks[i];
    if (a.mono === null || b.mono === null || b.mono - a.mono < IDLE_STRETCH_MS) continue;
    // Battery from the nearest ticks that carry a battery sample on either side.
    const hasBatt = (r) => num(r.o.batt) !== null || num(r.o.uah) !== null;
    const ba = ticks.slice(0, i).reverse().find(hasBatt) ?? a;
    const bb = ticks.slice(i).find(hasBatt) ?? b;
    const charging = bool(ba.o.chg) === true || bool(bb.o.chg) === true;
    out.push({
      from: a.t,
      to: b.t,
      gapMs: b.mono - a.mono,
      overnight: overlapsNight(a.t, b.t, night),
      battery: batteryBetween(ba, bb, charging),
    });
  }
  return out;
}

function processes(records) {
  const list = [];
  const exitReasons = {};
  const trigs = {};
  let cur = null;
  for (const r of records) {
    if (r.ev === 'proc_start') {
      const sr = num(r.o.sr);
      const bucket = num(r.o.bucket);
      cur = {
        at: r.t,
        ver: str(r.o.ver),
        sdk: num(r.o.sdk),
        boot: num(r.o.boot),
        sr,
        srName: sr !== null && sr >= 0 ? (START_REASONS[sr] ?? 'unknown') : 'unknown',
        notif: bool(r.o.notif),
        exempt: bool(r.o.exempt),
        exact: bool(r.o.exact),
        bucket,
        bucketName: bucket !== null ? (BUCKETS[bucket] ?? null) : null,
        wasWatch: num(r.o.was_watch) ?? 0,
        suppressed: bool(r.o.suppressed),
        trig: null,
        exits: arr(r.o.exits).filter((e) => e && typeof e === 'object').map((e) => ({
          ts: num(e.ts),
          reason: num(e.reason),
          rname: str(e.rname),
          status: num(e.status),
          imp: num(e.imp),
          desc: str(e.desc),
        })),
      };
      for (const e of cur.exits) countInto(exitReasons, e.rname ?? (e.reason !== null ? String(e.reason) : null));
      list.push(cur);
    } else if (r.ev === 'proc_trig') {
      const trig = str(r.o.trig);
      countInto(trigs, trig);
      if (cur && cur.trig === null) cur.trig = trig;
    }
  }
  return { starts: list.length, trigs, exitReasons, list };
}

function alarms(records) {
  const armed = records.filter((r) => r.ev === 'alarm_armed');
  const fired = records.filter((r) => r.ev === 'alarm_fired');
  const late = fired.map((r) => num(r.o.late)).filter((x) => x !== null);
  return {
    armed: armed.length,
    cancelled: armed.filter((r) => num(r.o.at) === 0).length,
    inexact: armed.filter((r) => bool(r.o.exact) === false).length,
    fired: fired.length,
    firedUnwanted: fired.filter((r) => bool(r.o.want) === false).length,
    late: stats(late),
    over5s: late.filter((x) => x > 5_000).length,
    over60s: late.filter((x) => x > 60_000).length,
    list: fired.map((r) => ({ at: num(r.o.at), late: num(r.o.late), want: bool(r.o.want) })),
  };
}

function services(records) {
  const acts = {};
  const refused = [];
  for (const r of records) {
    if (r.ev !== 'svc') continue;
    const act = str(r.o.act);
    countInto(acts, `${act ?? '?'}:${str(r.o.why) ?? '?'}${bool(r.o.again) === true ? ':again' : ''}`);
    if (act === 'refused') refused.push({ at: r.t, cls: str(r.o.why), site: str(r.o.site) });
  }
  return { acts, refused };
}

function misc(records) {
  const health = {};
  const errs = {};
  const reconcile = {};
  const dozeFrom = {};
  const cfg = [];
  let raw = 0;
  for (const r of records) {
    if (r.ev === 'health') countInto(health, `${str(r.o.what) ?? '?'}:${str(r.o.cls) ?? '?'}`);
    if (r.ev === 'err') countInto(errs, `${str(r.o.where) ?? '?'}:${str(r.o.cls) ?? '?'}`);
    if (r.ev === 'reconcile') countInto(reconcile, `${str(r.o.trig) ?? '?'}->${str(r.o.mode) ?? '?'}`);
    if (r.ev === 'doze') countInto(dozeFrom, `deep=${bool(r.o.idle)} light=${bool(r.o.lidle)} from=${str(r.o.from) ?? '?'}`);
    if (r.ev === 'raw') raw++;
    if (r.ev === 'oebb_cfg') cfg.push({ at: r.t, diff: arr(r.o.diff).map(str), ver: str(r.o.ver), ext: str(r.o.ext) });
  }
  return { health, errors: errs, reconcile, dozeSamples: dozeFrom, rawSaved: raw, oebbConfig: cfg };
}

// ---------------------------------------------------------------------------------------------
// Report

export function parseNight(spec) {
  const m = /^(\d{1,2})-(\d{1,2})$/.exec(String(spec ?? ''));
  if (!m) return null;
  const from = Number(m[1]);
  const to = Number(m[2]);
  if (from > 23 || to > 24 || from === to) return null;
  return { from, to: to % 24 };
}

/** Builds the report object from parsed records (in file and line order). */
export function buildReport(records, { files = [], bad = 0, night = { from: 22, to: 7 } } = {}) {
  annotate(records);
  const unknown = {};
  const events = {};
  for (const r of records) {
    countInto(events, r.ev);
    if (!KNOWN_EVENTS.has(r.ev)) countInto(unknown, r.ev);
  }
  const sessions = splitSessions(records).map((s, i) => {
    const first = s.records[0];
    const last = s.records[s.records.length - 1];
    return {
      n: i + 1,
      origin: s.origin,
      endReason: s.endReason,
      ...measure(s.records, { sameRunOnly: false }),
      from: first?.t ?? null,
      to: last?.t ?? null,
    };
  });
  const overall = measure(records, { sameRunOnly: true });
  const report = {
    input: { files: files.map((f) => path.basename(f)), lines: records.length, badLines: bad, events, unknownEvents: unknown },
    night,
    overall: {
      ...overall,
      workers: workers(records, night),
      idleStretches: idleStretches(records, night),
      processes: processes(records),
      alarms: alarms(records),
      services: services(records),
      ...misc(records),
    },
    sessions,
    fails: [],
    warnings: [],
  };

  for (const sp of [overall.spacing.wl, overall.spacing.oebb]) {
    if (sp.under > 0) {
      report.fails.push(
        `FAIL ${sp.key} ${sp.mode.replaceAll('_', ' ')} spacing ${fmtMs(sp.min.ms)} < ${fmtMs(sp.limitMs)} ` +
          `(${sp.under} of ${sp.pairs} pairs; smallest at ${fmtTime(sp.min.at)})`,
      );
    }
    if (sp.unmeasured > 0) report.warnings.push(`${sp.key}: ${sp.unmeasured} calls without st_up could not be measured`);
  }
  const wlWhy = overall.http.wl?.why ?? {};
  for (const [k, n] of Object.entries(wlWhy)) {
    if (/:(mc_316|http_403)$/.test(k)) report.warnings.push(`WARN wl answered ${k} ${n}x: open question 11, widen the period`);
  }
  if (bad > 0) report.warnings.push(`${bad} lines were not JSON objects and were skipped`);
  if (Object.keys(unknown).length) report.warnings.push(`unknown events ignored: ${Object.entries(unknown).map(([k, v]) => `${k} ${v}x`).join(', ')}`);
  const ow = report.overall.workers.overnightGaps;
  if (ow.over2h > 0) report.warnings.push(`${ow.over2h} overnight worker gaps over 2 h (open question 8)`);
  if (report.overall.alarms.over60s > 0) report.warnings.push(`${report.overall.alarms.over60s} start alarms fired over 60 s late (open question 3)`);
  return report;
}

// ---- text rendering ----

function pct(x) {
  return x === null || x === undefined ? '?' : `${(x * 100).toFixed(1)} %`;
}

function fixed(x, d = 2) {
  return x === null || x === undefined || !Number.isFinite(x) ? '?' : x.toFixed(d);
}

function statLine(s, f = fmtMs) {
  return s.n ? `n=${s.n} min ${f(s.min)} median ${f(s.median)} max ${f(s.max)}` : 'n=0';
}

function kv(obj) {
  const e = Object.entries(obj ?? {});
  return e.length ? e.map(([k, v]) => `${k} ${v}`).join(', ') : '-';
}

function histLine(h) {
  return LATE_BINS.map(([n]) => `${n.replaceAll('_', ' ')}: ${h[n]}`).join(' | ');
}

function batteryLine(b) {
  if (!b) return 'no battery samples';
  const parts = [
    `${b.pctFrom ?? '?'} % -> ${b.pctTo ?? '?'} % (drop ${b.dropPct ?? '?'} %, ${fixed(b.dropPctPerHour)} %/h)`,
    `counter drop ${b.dropUah === null ? '?' : `${fixed(b.dropUah / 1000, 1)} mAh`} (${fixed(b.dropMahPerHour, 1)} mAh/h, ~${fixed(b.dropPctFromCounterPerHour)} %/h)`,
    `over ${fixed(b.hours)} h`,
  ];
  if (b.charging) parts.push('CHARGING seen: ignore these figures');
  return parts.join('; ');
}

function spacingLine(sp) {
  const head = `${sp.key} ${sp.mode.replaceAll('_', ' ')} (limit ${fmtMs(sp.limitMs)}): calls ${sp.calls}, pairs ${sp.pairs}`;
  if (!sp.min) return `${head}, min n/a`;
  const verdict = sp.under > 0 ? `  <<< FAIL: ${sp.under} under the limit` : '  ok';
  return `${head}, min ${fmtMs(sp.min.ms)} at ${fmtTime(sp.min.at)}${verdict}`;
}

function renderMeasure(m, lines, indent) {
  const p = (s) => lines.push(indent + s);
  p(`ticks ${m.ticks.count}, missed ${m.ticks.missed}, late ${statLine(m.ticks.late)}`);
  p(`  lateness: ${histLine(m.ticks.lateHist)}${m.ticks.lateUnknown ? ` | unknown: ${m.ticks.lateUnknown}` : ''}`);
  p(`  longest gap between ticks: ${m.ticks.longestGap ? `${fmtMs(m.ticks.longestGap.ms)} (${fmtTime(m.ticks.longestGap.from)} -> ${fmtTime(m.ticks.longestGap.to)})` : 'n/a'}`);
  p(`spacing ${spacingLine(m.spacing.wl)}`);
  p(`spacing ${spacingLine(m.spacing.oebb)}`);
  const keys = Object.keys(m.http);
  if (!keys.length) p('http: none');
  for (const k of keys) {
    const h = m.http[k];
    p(`http ${k}: ${h.total} lines; ${kv(h.out)}`);
    if (Object.keys(h.why).length) p(`  reasons: ${kv(h.why)}`);
    if (Object.keys(h.codes).length) p(`  codes: ${kv(h.codes)}`);
    p(`  duration ${statLine(h.dur)}; gate wait ${statLine(h.wait)}`);
  }
  const c = m.changes;
  p(`changes: ${c.changes} (+${c.seeds} seed), notified ${c.notified}, not notified ${c.notNotified}; detect->notify ${statLine(c.latencyMs)}`);
  p(`battery: ${batteryLine(m.battery)}`);
  const d = m.doze;
  const dz = (name) => `${name} ${d[name].ticks} (${pct(d[name].share)}, late median ${fmtMs(d[name].late.median ?? NaN)} max ${fmtMs(d[name].late.max ?? NaN)})`;
  p(`doze: ${dz('deep')}; ${dz('light')}; ${dz('awake')}${d.unknown.ticks ? `; unknown ${d.unknown.ticks}` : ''}`);
  if (d.deep.ticks) p(`  deep idle lateness: ${histLine(d.deep.lateHist)}`);
  if (d.light.ticks) p(`  light idle lateness: ${histLine(d.light.lateHist)}`);
  p(`  screen-off ticks ${d.screenOffTicks}, battery-saver ticks ${d.powerSaveTicks}, network: ${kv(d.net)}`);
}

export function renderText(rep) {
  const L = [];
  L.push('Phase 0 evidence report');
  L.push(`files: ${rep.input.files.length ? rep.input.files.join(', ') : '-'}; lines ${rep.input.lines}, bad ${rep.input.badLines}`);
  L.push(`events: ${kv(rep.input.events)}`);
  L.push('');
  for (const f of rep.fails) L.push(`!!!!! ${f}`);
  if (rep.fails.length) L.push('');

  L.push(`== Watch sessions (${rep.sessions.length}) ==`);
  for (const s of rep.sessions) {
    L.push(`-- session ${s.n}: ${fmtTime(s.from)} -> ${fmtTime(s.to)} (${fmtMs(s.durationMs)}), origin ${s.origin}, end ${s.endReason}`);
    renderMeasure(s, L, '   ');
  }
  L.push('');
  L.push('== Overall ==');
  renderMeasure(rep.overall, L, '   ');
  L.push('   (overall longest tick gap counts only consecutive ticks of one loop run)');

  const o = rep.overall;
  const n = rep.night;
  L.push('');
  L.push(`== Periodic worker (overnight = Vienna ${n.from}:00-${n.to}:00) ==`);
  L.push(`   runs ${o.workers.runs}; actions: ${kv(o.workers.acts)}; buckets: ${kv(o.workers.buckets)}`);
  const wg = (g) => `${statLine(g)}; over 20 min: ${g.over20min}; over 2 h: ${g.over2h}`;
  L.push(`   all gaps: ${wg(o.workers.gaps)}`);
  L.push(`   overnight gaps: ${wg(o.workers.overnightGaps)}`);

  L.push('');
  L.push(`== Battery between sessions (no ticks for ${fmtMs(IDLE_STRETCH_MS)} or more) ==`);
  if (!o.idleStretches.length) L.push('   none');
  for (const st of o.idleStretches) {
    L.push(`   ${st.overnight ? 'overnight' : 'idle'} ${fmtTime(st.battery?.from)} -> ${fmtTime(st.battery?.to)} (${fmtMs(st.gapMs)}): ${batteryLine(st.battery)}`);
  }

  L.push('');
  L.push(`== Process starts (${o.processes.starts}) ==`);
  L.push(`   first triggers: ${kv(o.processes.trigs)}; exit reasons: ${kv(o.processes.exitReasons)}`);
  for (const p of o.processes.list) {
    L.push(
      `   ${fmtTime(p.at)} trig ${p.trig ?? '?'} sr ${p.sr ?? '?'} ${p.srName} ver ${p.ver ?? '?'} sdk ${p.sdk ?? '?'} boot ${p.boot ?? '?'} ` +
        `notif ${p.notif} exempt ${p.exempt} exact ${p.exact} bucket ${p.bucket ?? '?'}${p.bucketName ? ` ${p.bucketName}` : ''}` +
        `${p.wasWatch ? ` was_watch ${fmtTime(p.wasWatch)}` : ''}${p.suppressed ? ' SUPPRESSED' : ''}`,
    );
    for (const e of p.exits) {
      L.push(`      exit ${fmtTime(e.ts)} ${e.rname ?? '?'} (${e.reason ?? '?'}) status ${e.status ?? '?'} imp ${e.imp ?? '?'}${e.desc ? ` "${e.desc}"` : ''}`);
    }
  }

  L.push('');
  const a = o.alarms;
  L.push('== Start alarm ==');
  L.push(`   armed ${a.armed} (cancelled ${a.cancelled}, inexact ${a.inexact}); fired ${a.fired} (not wanted ${a.firedUnwanted})`);
  L.push(`   lateness ${statLine(a.late)}; over 5 s: ${a.over5s}; over 60 s: ${a.over60s}`);

  L.push('');
  L.push('== Service and health ==');
  L.push(`   svc: ${kv(o.services.acts)}`);
  for (const r of o.services.refused) L.push(`   REFUSED ${fmtTime(r.at)} ${r.cls ?? '?'} at ${r.site ?? '?'}`);
  L.push(`   reconcile: ${kv(o.reconcile)}`);
  L.push(`   health: ${kv(o.health)}`);
  L.push(`   errors: ${kv(o.errors)}`);
  L.push(`   doze samples: ${kv(o.dozeSamples)}`);
  L.push(`   raw bodies saved: ${o.rawSaved}; oebb config differences: ${o.oebbConfig.length ? o.oebbConfig.map((c) => `${fmtTime(c.at)} ${c.diff.join('/')}`).join(', ') : '-'}`);

  L.push('');
  L.push('== Verdict ==');
  if (!rep.fails.length) L.push('   no spacing FAIL');
  for (const f of rep.fails) L.push(`   ${f}`);
  for (const w of rep.warnings) L.push(`   ${w}`);
  return L.join('\n') + '\n';
}

// ---------------------------------------------------------------------------------------------
// CLI

export async function readEvidence(target) {
  const files = await listFiles(target);
  const records = [];
  let bad = 0;
  for (const f of files) {
    const parsed = parseText(await readFile(f, 'utf8'), path.basename(f));
    records.push(...parsed.records);
    bad += parsed.bad;
  }
  return { files, records, bad };
}

export async function main(argv) {
  const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  let target = null;
  let json = false;
  let night = { from: 22, to: 7 };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--json') json = true;
    else if (a === '--night') {
      night = parseNight(argv[++i]);
      if (!night) {
        process.stderr.write('--night expects hours like 22-7\n');
        return 2;
      }
    } else if (a === '--help' || a === '-h') {
      process.stdout.write('usage: node tools/phase0-report.mjs [folder-or-file] [--json] [--night 22-7]\n');
      return 0;
    } else if (!target) target = a;
    else {
      process.stderr.write(`unexpected argument: ${a}\n`);
      return 2;
    }
  }
  target = path.resolve(target ?? path.join(repoRoot, '.local', 'phase0', 'evidence'));
  let input;
  try {
    input = await readEvidence(target);
  } catch (e) {
    process.stderr.write(`cannot read evidence at ${target}: ${e.code ?? e.message}\n`);
    return 2;
  }
  if (!input.files.length) {
    process.stderr.write(`no .jsonl files in ${target}\n`);
    return 2;
  }
  const report = buildReport(input.records, { files: input.files, bad: input.bad, night });
  process.stdout.write(json ? `${JSON.stringify(report, null, 2)}\n` : renderText(report));
  return report.fails.length ? 1 : 0;
}

const invokedDirectly = import.meta.main ?? (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url));
if (invokedDirectly) {
  main(process.argv.slice(2)).then((code) => {
    process.exitCode = code;
  });
}
