// The Wiener Linien snapshot job (website.md 1.5). One run sends at most one request to Wiener Linien, records the
// answer in the delivery log <data>/wl/window.json when it carries news (log.mjs, JOB_POLICY), rolls the window and
// writes the file and a commit message only when something changed. It has no reducer and no ÖBB code path.
// Plain Node 24, no install.
//   node tools/snapshot/run.mjs --data <dir> [--prev-run <iso>] [--repo-size-kb <n>] [--message-file <file>]
//                               [--body <file>] [--now <iso>]
// --prev-run   start of the previous completed run of the workflow ("" when unknown: only the log's time counts)
// --body       read a recorded answer instead of requesting one (it stands for an HTTP 200 answer); no network
// --now        fix the clock
// Exit code 0; 1 when the window cannot be read, or on the first occurrence of an error of the job itself.
import fs from 'node:fs/promises';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { readWl } from '../golden/engine.mjs';
import { iso } from '../golden/model-json.mjs';
import { emptyLog, parseLog, recordPoll, rollWindow, serializeLog, validateLog, JOB_POLICY, JOB_ROLL } from './log.mjs';
import { decide } from './decide.mjs';

export const JOB_VERSION = '1.0.0';
export const USER_AGENT = `OeffiSpotti/${JOB_VERSION} (+https://github.com/Memes4Phil/oeffi-spotti)`;
export const WL_URL = 'https://www.wienerlinien.at/ogd_realtime/trafficInfoList?name=stoerunglang&name=stoerungkurz&name=aufzugsinfo&name=fahrtreppeninfo';
export const CRON = '3-58/5 * * * *';
export const TIMEOUT_MS = 20_000;

const OPTIONS = { '--data': 'data', '--prev-run': 'prevRun', '--repo-size-kb': 'repoSizeKb', '--message-file': 'messageFile', '--body': 'body', '--now': 'now' };

function parseArgs(argv) {
  const raw = {};
  for (let i = 0; i < argv.length; i += 2) {
    const name = OPTIONS[argv[i]];
    if (!name) throw new Error('unknown option ' + argv[i]);
    if (i + 1 >= argv.length) throw new Error('missing value for ' + argv[i]);
    raw[name] = argv[i + 1];
  }
  if (!raw.data) throw new Error('--data <dir> is required');
  const time = (v) => { const t = v ? Date.parse(v) : NaN; return Number.isFinite(t) ? t : null; };
  const now = raw.now ? time(raw.now) : null;
  if (raw.now && now == null) throw new Error('--now is not a time: ' + raw.now);
  const kb = raw.repoSizeKb != null && /^\d+(\.\d+)?$/.test(raw.repoSizeKb.trim()) ? Number(raw.repoSizeKb) : null;
  return { data: raw.data, prevRun: time(raw.prevRun), repoSizeKb: kb, messageFile: raw.messageFile || null, body: raw.body || null, now };
}

// Vienna wall time of an instant, from the golden files' ISO form
const hhmm = (ms) => iso(ms).slice(11, 16);
const hhmmss = (ms) => iso(ms).slice(11, 19);
const ddmm = (ms) => { const s = iso(ms); return `${s.slice(8, 10)}.${s.slice(5, 7)}.`; };
const utf8Bytes = (s) => Buffer.byteLength(s, 'utf8');
const unique = (xs) => [...new Set(xs)];
const jobInfo = (repoSizeKb, error = null) => ({ version: JOB_VERSION, userAgent: USER_AGENT, cron: CRON, heartbeatMs: JOB_POLICY.heartbeatMs, repoSizeKb, error });

// an answer, healthy or not, as a delivery
function classify(at, http, text, bytes, ms) {
  const base = { at, capped: false, http, bytes, ms };
  const html = /^\s*</.test(text) ? ['html_answer'] : [];
  if (http !== 200) return { ...base, outcome: 'REFUSED', why: 'http_' + http, items: null, anomalies: html };
  const r = readWl(text);
  if (r.outcome !== 'OK') return { ...base, outcome: 'REFUSED', why: r.why, items: null, anomalies: html };
  return { ...base, outcome: 'OK', why: '', items: r.items, anomalies: unique([...r.anomalies, ...html]) };
}

// the token of a failed request: timeout, the system error code, else fetch_failed
function failureToken(e) {
  if (e?.name === 'AbortError' || e?.name === 'TimeoutError') return 'timeout';
  const code = e?.cause?.code ?? e?.code;
  return typeof code === 'string' && /^[A-Z][A-Z0-9_]{1,40}$/.test(code) ? code : 'fetch_failed';
}

// the one request of this run; failures of the network become NO_ANSWER, never an exception
async function request(doFetch, at, clock) {
  const t0 = clock();
  let res, buf;
  try {
    res = await doFetch(WL_URL, {
      headers: { 'User-Agent': USER_AGENT, Accept: 'application/json' },
      signal: AbortSignal.timeout(TIMEOUT_MS),
      redirect: 'follow',
    });
    buf = await res.arrayBuffer();
  } catch (e) {
    return { at, outcome: 'NO_ANSWER', why: failureToken(e), items: null, capped: false, http: null, bytes: null, ms: Math.max(0, Math.round(clock() - t0)), anomalies: [] };
  }
  const ms = Math.max(0, Math.round(clock() - t0));
  return { status: res.status, text: new TextDecoder('utf-8').decode(buf), bytes: buf.byteLength, ms };
}

/**
 * The commit message: Vienna time and counts only. `result`: {record, rolled, from, bytes, cleared, error}.
 *   wl 17:05 +2 ~1 -3, 64 items | wl 17:15 unchanged (heartbeat) | wl 17:20 unchanged (confirms 3 gone)
 *   wl 17:25 refused mc_316 | wl 03:05 window from 12.12. 03:03, 412 KB | wl 17:30 job error job_error:record
 */
export function commitMessage(result, now) {
  const head = `wl ${hhmm(now)} `;
  if (result.error) return head + 'job error ' + result.error;
  const parts = [];
  const rec = result.record;
  if (rec?.recorded) {
    const p = rec.log.polls[rec.log.polls.length - 1];
    if (rec.reason === 'base') parts.push(`base, ${p.n} items`);
    else if (rec.reason === 'failure') parts.push(`${p.outcome === 'REFUSED' ? 'refused' : 'no answer'} ${p.why}`);
    else if (rec.reason === 'change') parts.push(`+${rec.appeared} ~${rec.changed} -${rec.gone}, ${p.n} items`);
    else if (rec.reason === 'confirm') {
      const prev = rec.log.polls[rec.log.polls.length - 2];
      parts.push(prev?.gone.length ? `unchanged (confirms ${prev.gone.length} gone)` : 'unchanged (confirms the change)');
    } else parts.push(`unchanged (${rec.reason})`);
  }
  if (result.rolled) parts.push(result.from != null ? `window from ${ddmm(result.from)} ${hhmm(result.from)}, ${Math.round(result.bytes / 1024)} KB` : 'window emptied');
  if (result.cleared) parts.push('job error cleared');
  return head + (parts.length ? parts.join('; ') : 'unchanged');
}

/** Runs the job once; returns the exit code. `deps` replaces fetch, the clock and the file system (tests). */
export async function main(argv, deps = {}) {
  const print = deps.print ?? ((s) => console.log(s));
  let args;
  try { args = parseArgs(argv); } catch (e) { print('usage: ' + e.message); return 2; }
  const clock = deps.now ?? Date.now;
  const now = args.now ?? clock();
  const readFile = deps.readFile ?? ((p) => fs.readFile(p, 'utf8'));
  const writeFile = deps.writeFile ?? (async (p, text) => { await fs.mkdir(path.dirname(p), { recursive: true }); await fs.writeFile(p, text, 'utf8'); });
  const doFetch = deps.fetch ?? globalThis.fetch;
  const windowPath = path.join(args.data, 'wl', 'window.json');
  let body = null;
  if (args.body) {
    try { body = await readFile(args.body); } catch (e) { print(`usage: cannot read --body: ${e?.code ?? e?.message}`); return 2; }
  }

  // 1. read the window; a missing file starts an empty log, an unreadable one stops the job without writing
  let log;
  let text = null;
  try {
    text = await readFile(windowPath);
  } catch (e) {
    if (e?.code !== 'ENOENT') { print(`read_window: ${e?.code ?? e?.message}`); return 1; }
  }
  if (text == null) log = emptyLog('wl', 'wl.trafficInfoList');
  else {
    const r = parseLog(text);
    if (!r.ok) { print(`read_window: ${r.why}`); return 1; }
    if (r.log.source !== 'wl') { print('read_window: source ' + r.log.source); return 1; }
    log = r.log;
  }

  let step = 'decide';
  try {
    // 2. decide
    const dec = decide(log, now, args.prevRun);
    if (!dec.request) { print(`skip: ${dec.reason} until ${hhmmss(dec.until)}`); return 0; }
    // 3. request (or the recorded body) and 4. classify
    step = 'request';
    const answer = body != null ? { status: 200, text: body, bytes: utf8Bytes(body), ms: null } : await request(doFetch, now, clock);
    step = 'classify';
    const delivery = answer.outcome ? answer : classify(now, answer.status, answer.text, answer.bytes, answer.ms);
    print(`wl ${hhmmss(now)} ${delivery.outcome}${delivery.why ? ' ' + delivery.why : ''}${delivery.items ? `, ${delivery.items.length} items` : ''}`
      + `${delivery.http != null ? ', http ' + delivery.http : ''}${delivery.bytes != null ? `, ${delivery.bytes} bytes` : ''}${delivery.ms != null ? `, ${delivery.ms} ms` : ''}`
      + `${delivery.anomalies.length ? ', anomalies ' + delivery.anomalies.join(',') : ''}`);
    // 5. record and roll
    step = 'record';
    const rec = recordPoll(log, delivery, JOB_POLICY);
    step = 'roll';
    const roll = rollWindow(rec.log, now, JOB_ROLL);
    const cleared = log.job?.error != null;
    // 6. write only if needed
    if (!rec.recorded && !roll.rolled && !cleared) { print('unchanged'); return 0; }
    // 7. write
    step = 'write';
    const repoSizeKb = roll.rolled || !log.job ? (args.repoSizeKb ?? log.job?.repoSizeKb ?? null) : log.job.repoSizeKb;
    const next = { ...roll.log, writtenAt: iso(now), job: jobInfo(repoSizeKb) };
    step = 'validate';
    const v = validateLog(next);
    if (!v.ok) throw new Error('the new window is invalid: ' + v.why);
    step = 'write';
    const out = serializeLog(next);
    const message = commitMessage({ record: rec, rolled: roll.rolled, from: roll.from, bytes: utf8Bytes(out), cleared }, now);
    await writeFile(windowPath, out);
    if (args.messageFile) await writeFile(args.messageFile, message + '\n');
    print(message);
    return 0;
  } catch (e) {
    // 8. an error of the job itself: written into the file once, so that the run is red once and the site shows it
    const token = 'job_error:' + step;
    print(`${token}: ${e?.message ?? e}`);
    if (log.job?.error?.token === token) { print('same error as in the last written window, nothing written'); return 0; }
    try {
      const old = { ...log, writtenAt: iso(now), job: jobInfo(log.job?.repoSizeKb ?? null, { token, at: iso(now) }) };
      await writeFile(windowPath, serializeLog(old));
      if (args.messageFile) await writeFile(args.messageFile, commitMessage({ error: token }, now) + '\n');
    } catch (e2) {
      print('the error could not be written: ' + (e2?.message ?? e2));
    }
    return 1;
  }
}

const started = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (started) process.exitCode = await main(process.argv.slice(2));
