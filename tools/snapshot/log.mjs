// The delivery log (website.md 1.2 to 1.4): what a source delivered per recorded poll, as item diffs with the
// items kept verbatim. The snapshot job writes it as wl/window.json; the site keeps its own ÖBB deliveries in the
// same format in this browser only. Pure functions without Node modules, bundled by the site: no clock, no I/O.
//
// Format (schema 1): polls oldest first with strictly increasing `at`. The first OK poll is the base and lists the
// full item map in `set`; a later OK poll lists only the items that appeared or changed (`set`: raw id and the
// reducer's 16-hex content hash) and the raw ids no longer delivered (`gone`), both sorted by raw id. Failures
// carry no items. `payloads` maps every referenced hash to {c: category, raw: item}, in order of first reference.
import { viennaOffsetAt, viennaLocal, HOUR } from '../golden/engine.mjs';
import { iso } from '../golden/model-json.mjs';

export const LOG_SCHEMA = 1;
/** The snapshot job: record a poll only when it carries news, confirms an absence, recovers, or as a heartbeat. */
export const JOB_POLICY = Object.freeze({ recordAll: false, heartbeatMs: 600_000 });
/** The browser's ÖBB log: record every delivery. */
export const LOCAL_POLICY = Object.freeze({ recordAll: true, heartbeatMs: 0 });
export const JOB_ROLL = Object.freeze({ keepMs: 86_400_000, boundaryHour: 3, maxBytes: 1_500_000 });
export const LOCAL_ROLL = Object.freeze({ keepMs: 604_800_000, boundaryHour: 3, maxBytes: 1_000_000 });

const FEEDS = { wl: 'wl.trafficInfoList', oebb: 'oebb.HimSearch' };
const WL_ATTRIBUTION = 'Datenquelle: Stadt Wien – data.wien.gv.at';
const WL_LICENSE = 'CC BY 4.0';
const OUTCOMES = new Set(['OK', 'REFUSED', 'NO_ANSWER']);
const REASONS = new Set(['base', 'failure', 'change', 'confirm', 'recovery', 'heartbeat', 'all']);
const HASH = /^[0-9a-f]{16}$/;
const ISO = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}[+-]\d{2}:\d{2}$/;
const TOP_KEYS = ['schema', 'source', 'feed', 'attribution', 'license', 'writtenAt', 'job', 'polls', 'payloads'];
const POLL_KEYS = ['at', 'outcome', 'why', 'reason', 'n', 'capped', 'set', 'gone', 'http', 'bytes', 'ms', 'anomalies'];
const JOB_KEYS = ['version', 'userAgent', 'cron', 'heartbeatMs', 'repoSizeKb', 'error'];
const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const atOf = (p) => Date.parse(p.at);
const isOk = (p) => p.outcome === 'OK';

export function emptyLog(source, feed) {
  const wl = source === 'wl';
  return {
    schema: LOG_SCHEMA, source, feed,
    attribution: wl ? WL_ATTRIBUTION : null, license: wl ? WL_LICENSE : null,
    writtenAt: null, job: null, polls: [], payloads: {},
  };
}

export function lastRecorded(log) {
  return log.polls.length ? log.polls[log.polls.length - 1] : null;
}

// applies the item diff of an OK poll to the map raw id -> hash (the delivered items after that poll)
function applyPoll(map, p) {
  if (!isOk(p)) return;
  if (p.reason === 'base') map.clear();
  for (const id of p.gone) map.delete(id);
  for (const [id, h] of p.set) map.set(id, h);
}

function itemsAfter(polls, upto = polls.length - 1) {
  const map = new Map();
  for (let i = 0; i <= upto; i++) applyPoll(map, polls[i]);
  return map;
}

// true when the newest poll is a non-base OK poll that changed the content of an item it delivered before.
// A changed item can move to another part (a display text edited in place keeps its raw id), so the old part
// is absent once, exactly as when its item is gone; the next poll confirms that absence.
function changedIn(polls) {
  const last = polls[polls.length - 1];
  if (!last || !isOk(last) || last.reason === 'base' || !last.set.length) return false;
  const before = itemsAfter(polls, polls.length - 2);
  return last.set.some(([id]) => before.has(id));
}

/**
 * Records one delivery. Pure: `log` is never mutated; a recorded poll gives a new log object.
 * The first matching row wins (website.md 1.3): base, failure, change, confirm, recovery, heartbeat, then
 * `all` under a policy that records everything. `confirm` follows a poll with gone rows or with changed items.
 * A heartbeat of 0 means none. Throws when `d.at` is not after the newest recorded poll.
 */
export function recordPoll(log, d, policy) {
  if (!Number.isSafeInteger(d.at)) throw new TypeError('recordPoll: at must be epoch milliseconds');
  if (!OUTCOMES.has(d.outcome)) throw new TypeError('recordPoll: unknown outcome ' + d.outcome);
  const last = lastRecorded(log);
  if (last && !(d.at > atOf(last))) throw new RangeError(`recordPoll: ${iso(d.at)} is not after the newest recorded poll ${last.at}`);
  const ok = d.outcome === 'OK';
  let reason = null, set = [], gone = [], appeared = 0, changed = 0, delivered = null;
  if (ok) {
    delivered = new Map();
    for (const it of d.items ?? []) {
      if (delivered.has(it.rawId)) throw new Error('recordPoll: raw id delivered twice: ' + it.rawId);
      if (!HASH.test(it.hash)) throw new Error('recordPoll: not a 16-hex hash: ' + it.rawId);
      delivered.set(it.rawId, it);
    }
    const ids = [...delivered.keys()].sort(cmp);
    if (!log.polls.some(isOk)) {
      reason = 'base';
      set = ids.map((id) => [id, delivered.get(id).hash]);
      appeared = ids.length;
    } else {
      const prev = itemsAfter(log.polls);
      for (const id of ids) {
        const h = delivered.get(id).hash;
        if (!prev.has(id)) { appeared++; set.push([id, h]); } else if (prev.get(id) !== h) { changed++; set.push([id, h]); }
      }
      gone = [...prev.keys()].filter((id) => !delivered.has(id)).sort(cmp);
      if (set.length || gone.length) reason = 'change';
      else if (last.gone.length || changedIn(log.polls)) reason = 'confirm';
      else if (!isOk(last)) reason = 'recovery';
      else if (policy.heartbeatMs > 0 && d.at - atOf(last) >= policy.heartbeatMs) reason = 'heartbeat';
      else if (policy.recordAll) reason = 'all';
    }
  } else {
    reason = 'failure';
  }
  if (!reason) return { log, recorded: false, reason: 'unchanged', appeared: 0, changed: 0, gone: 0 };
  const poll = {
    at: iso(d.at), outcome: d.outcome, why: d.why ?? '', reason,
    n: ok ? delivered.size : null, capped: ok ? !!d.capped : false,
    set, gone,
    http: d.http ?? null, bytes: d.bytes ?? null, ms: d.ms ?? null,
    anomalies: [...(d.anomalies ?? [])],
  };
  const payloads = { ...log.payloads };
  for (const [id, h] of set) {
    if (!Object.hasOwn(payloads, h)) {
      const it = delivered.get(id);
      payloads[h] = { c: it.category, raw: it.raw };
    }
  }
  return {
    log: { ...log, polls: [...log.polls, poll], payloads },
    recorded: true, reason, appeared, changed, gone: gone.length,
  };
}

/**
 * The reducer's input, oldest first: OK polls carry the full delivered item list (in raw-id order), failures
 * their token. With `after`, only polls whose `at` is later are returned; the item lists still count from the base.
 */
export function foldInputs(log, after) {
  const out = [];
  const map = new Map();
  for (const p of log.polls) {
    applyPoll(map, p);
    const at = atOf(p);
    if (after != null && !(at > after)) continue;
    if (!isOk(p)) {
      out.push({ source: log.source, at, outcome: p.outcome, why: p.why });
      continue;
    }
    const items = [...map.keys()].sort(cmp).map((id) => {
      const hash = map.get(id);
      const pl = log.payloads[hash];
      if (!pl) throw new Error('foldInputs: no payload for ' + hash);
      return { source: log.source, rawId: id, category: pl.c, hash, raw: pl.raw };
    });
    out.push({ source: log.source, at, outcome: 'OK', items, anomalies: [...p.anomalies], capped: p.capped });
  }
  return out;
}

/** The latest `boundaryHour`:00 Vienna time that is not later than `now - keepMs`. */
export function windowCut(now, opts) {
  const t = now - opts.keepMs;
  const local = new Date(t + viennaOffsetAt(t));
  const y = local.getUTCFullYear(), mo = local.getUTCMonth(), d = local.getUTCDate();
  const cut = viennaLocal(y, mo, d, opts.boundaryHour);
  return cut <= t ? cut : viennaLocal(y, mo, d - 1, opts.boundaryHour);
}

// the payloads referenced by `polls`, in order of first reference
function payloadsFor(polls, all) {
  const out = {};
  for (const p of polls) {
    for (const [, h] of p.set) {
      if (Object.hasOwn(out, h)) continue;
      if (!Object.hasOwn(all, h)) throw new Error('rollWindow: no payload for ' + h);
      out[h] = all[h];
    }
  }
  return out;
}

// the OK poll at index ix becomes the base (full item map); older polls and unreferenced payloads go
function rebaseAt(log, ix) {
  const map = itemsAfter(log.polls, ix);
  const base = { ...log.polls[ix], reason: 'base', set: [...map.keys()].sort(cmp).map((id) => [id, map.get(id)]), gone: [] };
  const polls = [base, ...log.polls.slice(ix + 1)];
  return { ...log, polls, payloads: payloadsFor(polls, log.payloads) };
}

// UTF-8 length of a string without allocating it
function utf8Length(s) {
  let n = 0;
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i);
    if (c < 0x80) n += 1;
    else if (c < 0x800) n += 2;
    else if (c >= 0xd800 && c <= 0xdbff && i + 1 < s.length && (s.charCodeAt(i + 1) & 0xfc00) === 0xdc00) { n += 4; i++; }
    else n += 3;
  }
  return n;
}

/**
 * Rolls the window (website.md 1.4). When the oldest poll is before the cut and an OK poll at or after the cut
 * exists, the log is rebased there. A log of failures only keeps the failures since the cut. Then, while the
 * serialized log is over `maxBytes`, it is rebased at the first OK poll at or after cut + 12 h, cut + 24 h, …,
 * until it fits or the last OK poll is the oldest poll. `from` is the `at` of the oldest poll after the roll.
 */
export function rollWindow(log, now, opts) {
  let cur = log, rolled = false;
  const cut = windowCut(now, opts);
  if (cur.polls.length && atOf(cur.polls[0]) < cut) {
    const ix = cur.polls.findIndex((p) => isOk(p) && atOf(p) >= cut);
    if (ix > 0) { cur = rebaseAt(cur, ix); rolled = true; }
    else if (ix < 0 && !cur.polls.some(isOk)) { cur = { ...cur, polls: cur.polls.filter((p) => atOf(p) >= cut) }; rolled = true; }
  }
  let size = utf8Length(serializeLog(cur));
  for (let k = 1; size > opts.maxBytes; k++) {
    let lastOk = -1;
    for (let i = cur.polls.length - 1; i >= 0; i--) if (isOk(cur.polls[i])) { lastOk = i; break; }
    if (lastOk <= 0) break;
    let ix = cur.polls.findIndex((p) => isOk(p) && atOf(p) >= cut + k * 12 * HOUR);
    if (ix < 0) ix = lastOk;
    if (ix > 0) {
      cur = rebaseAt(cur, ix);
      rolled = true;
      size = utf8Length(serializeLog(cur));
    }
  }
  return { log: cur, rolled, from: cur.polls.length ? atOf(cur.polls[0]) : null };
}

/** The fixed serialization of 1.2: the same state always gives the same bytes. */
export function serializeLog(log) {
  const J = JSON.stringify;
  const job = log.job == null ? null : {
    version: log.job.version, userAgent: log.job.userAgent, cron: log.job.cron, heartbeatMs: log.job.heartbeatMs,
    repoSizeKb: log.job.repoSizeKb ?? null,
    error: log.job.error == null ? null : { token: log.job.error.token, at: log.job.error.at },
  };
  const head = J({
    schema: log.schema, source: log.source, feed: log.feed,
    attribution: log.attribution ?? null, license: log.license ?? null, writtenAt: log.writtenAt ?? null, job,
  }).slice(0, -1) + ',';
  const polls = log.polls.map((p) => J({
    at: p.at, outcome: p.outcome, why: p.why, reason: p.reason, n: p.n ?? null, capped: p.capped,
    set: p.set, gone: p.gone, http: p.http ?? null, bytes: p.bytes ?? null, ms: p.ms ?? null, anomalies: p.anomalies,
  }));
  const seen = new Set();
  const payloads = [];
  for (const p of log.polls) {
    for (const [, h] of p.set) {
      if (seen.has(h)) continue;
      seen.add(h);
      const pl = log.payloads[h];
      if (!pl) throw new Error('serializeLog: no payload for ' + h);
      payloads.push(J(h) + ':' + J({ c: pl.c, raw: pl.raw }));
    }
  }
  const lines = (xs) => xs.join(',\n') + (xs.length ? '\n' : '');
  return head + '\n"polls":[\n' + lines(polls) + '],\n"payloads":{\n' + lines(payloads) + '}}\n';
}

// ---------- validation ----------
class Bad extends Error {}
const bad = (path) => { throw new Bad(path); };
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const isIso = (v) => typeof v === 'string' && ISO.test(v) && Number.isFinite(Date.parse(v));
const isCount = (v) => Number.isSafeInteger(v) && v >= 0;
const nullOr = (v, test) => v === null || test(v);
function exactKeys(o, keys, path) {
  if (!isObj(o)) bad(path || 'root');
  for (const k of keys) if (!Object.hasOwn(o, k)) bad((path ? path + '.' : '') + k);
  for (const k of Object.keys(o)) if (!keys.includes(k)) bad((path ? path + '.' : '') + k);
}

/** Checks shape and consistency; `why` is "schema_<n>" or "shape:<path>". */
export function validateLog(json) {
  try {
    if (!isObj(json)) bad('root');
    if (json.schema !== LOG_SCHEMA) {
      if (Number.isSafeInteger(json.schema)) return { ok: false, why: 'schema_' + json.schema };
      bad('schema');
    }
    exactKeys(json, TOP_KEYS, '');
    if (!Object.hasOwn(FEEDS, json.source)) bad('source');
    if (json.feed !== FEEDS[json.source]) bad('feed');
    if (!nullOr(json.attribution, (v) => typeof v === 'string')) bad('attribution');
    if (!nullOr(json.license, (v) => typeof v === 'string')) bad('license');
    if (!nullOr(json.writtenAt, isIso)) bad('writtenAt');
    if (json.job !== null) {
      const j = json.job;
      exactKeys(j, JOB_KEYS, 'job');
      for (const k of ['version', 'userAgent', 'cron']) if (typeof j[k] !== 'string') bad('job.' + k);
      if (!isCount(j.heartbeatMs)) bad('job.heartbeatMs');
      if (!nullOr(j.repoSizeKb, (v) => typeof v === 'number' && Number.isFinite(v) && v >= 0)) bad('job.repoSizeKb');
      if (j.error !== null) {
        exactKeys(j.error, ['token', 'at'], 'job.error');
        if (typeof j.error.token !== 'string' || !j.error.token) bad('job.error.token');
        if (!isIso(j.error.at)) bad('job.error.at');
      }
    }
    if (!Array.isArray(json.polls)) bad('polls');
    if (!isObj(json.payloads)) bad('payloads');
    const map = new Map();
    const referenced = new Set();
    let prevAt = -Infinity, seenOk = false;
    json.polls.forEach((p, i) => {
      const at = `polls[${i}]`;
      exactKeys(p, POLL_KEYS, at);
      if (!isIso(p.at)) bad(at + '.at');
      if (!(Date.parse(p.at) > prevAt)) bad(at + '.at');
      prevAt = Date.parse(p.at);
      if (!OUTCOMES.has(p.outcome)) bad(at + '.outcome');
      if (typeof p.why !== 'string') bad(at + '.why');
      if (!REASONS.has(p.reason)) bad(at + '.reason');
      if (typeof p.capped !== 'boolean') bad(at + '.capped');
      for (const k of ['http', 'bytes', 'ms']) if (!nullOr(p[k], (v) => typeof v === 'number' && Number.isFinite(v) && v >= 0)) bad(at + '.' + k);
      if (!Array.isArray(p.anomalies) || !p.anomalies.every((a) => typeof a === 'string')) bad(at + '.anomalies');
      if (!Array.isArray(p.set)) bad(at + '.set');
      if (!Array.isArray(p.gone)) bad(at + '.gone');
      p.set.forEach((e, k) => {
        if (!Array.isArray(e) || e.length !== 2 || typeof e[0] !== 'string' || !e[0] || typeof e[1] !== 'string' || !HASH.test(e[1])) bad(`${at}.set[${k}]`);
        if (k > 0 && !(p.set[k - 1][0] < e[0])) bad(`${at}.set[${k}]`);
      });
      p.gone.forEach((id, k) => {
        if (typeof id !== 'string' || !id) bad(`${at}.gone[${k}]`);
        if (k > 0 && !(p.gone[k - 1] < id)) bad(`${at}.gone[${k}]`);
      });
      if (!isOk(p)) {
        if (p.reason !== 'failure') bad(at + '.reason');
        if (p.set.length) bad(at + '.set');
        if (p.gone.length) bad(at + '.gone');
        if (p.n !== null) bad(at + '.n');
        if (p.capped) bad(at + '.capped');
        return;
      }
      if (p.reason === 'failure') bad(at + '.reason');
      if ((p.reason === 'base') !== !seenOk) bad(at + '.reason');
      if (!seenOk && p.gone.length) bad(at + '.gone');
      if (seenOk) {
        p.gone.forEach((id, k) => { if (!map.has(id)) bad(`${at}.gone[${k}]`); });
        p.set.forEach(([id, h], k) => { if (map.get(id) === h || p.gone.includes(id)) bad(`${at}.set[${k}]`); });
      }
      seenOk = true;
      applyPoll(map, p);
      for (const [, h] of p.set) referenced.add(h);
      if (p.n !== map.size) bad(at + '.n');
    });
    for (const h of referenced) {
      const pl = json.payloads[h];
      if (!Object.hasOwn(json.payloads, h)) bad(`payloads.${h}`);
      exactKeys(pl, ['c', 'raw'], `payloads.${h}`);
      if (typeof pl.c !== 'string' || !pl.c) bad(`payloads.${h}.c`);
      if (!isObj(pl.raw)) bad(`payloads.${h}.raw`);
    }
    for (const h of Object.keys(json.payloads)) if (!referenced.has(h)) bad(`payloads.${h}`);
    return { ok: true, log: json };
  } catch (e) {
    if (e instanceof Bad) return { ok: false, why: 'shape:' + e.message };
    throw e;
  }
}

export function parseLog(text) {
  let json;
  try { json = JSON.parse(text); } catch { return { ok: false, why: 'non_json' }; }
  return validateLog(json);
}
