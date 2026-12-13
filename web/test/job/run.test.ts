// The job script (tools/snapshot/run.mjs, website.md 1.5): main() with an injected fetch and an in-memory folder,
// and once as a real process on a temporary folder, offline with --body. Nothing here sends a request.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { afterAll, describe, expect, it } from 'vitest';
import { commitMessage, JOB_VERSION, main, USER_AGENT, WL_URL } from '../../../tools/snapshot/run.mjs';
import { parseLog, recordPoll, emptyLog, JOB_POLICY } from '../../../tools/snapshot/log.mjs';
import { readWl } from '../../../tools/golden/engine.mjs';
import { iso } from '../../../tools/golden/model-json.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const PHONE = path.join(ROOT, 'fixtures', 'raw', '20261212T2123-phone', 'wl');
const phone = (f: string) => fs.readFileSync(path.join(PHONE, f), 'utf8');
const SEED = phone('20261212T212318-484-seed.json');
const GONE1 = phone('20261212T212359-260-gone.json');
const CHANGE = phone('20261212T215501-535-change.json');
const MIN = 60_000;
const T = (k: number) => Date.parse('2026-12-12T21:25:00.000+01:00') + k * 5 * MIN; // 21:25, 21:30, …

const DATA = path.join('mem', 'data');
const WINDOW = path.join(DATA, 'wl', 'window.json');
const MSG = path.join('mem', 'msg.txt');
const MC316 = JSON.stringify({ message: { value: 'Rate limit exceeded', messageCode: 316, serverTime: '2026-12-12T21:25:00.000+0100' } });
const HTML = '\n  <!DOCTYPE html><html><head><title>Bitte warten</title></head><body>Zugriff geprüft</body></html>';

// every text the job wrote or printed in this file, checked at the end for ÖBB markers
const outputs: string[] = [];

class Mem {
  files = new Map<string, string>();
  writes: string[] = [];
  failWrites = 0; // the next n writes of the window fail
  readFile = async (p: string) => {
    if (!this.files.has(p)) throw Object.assign(new Error('no such file ' + p), { code: 'ENOENT' });
    return this.files.get(p)!;
  };
  writeFile = async (p: string, text: string) => {
    if (p === WINDOW && this.failWrites > 0) {
      this.failWrites--;
      throw Object.assign(new Error('disk full'), { code: 'ENOSPC' });
    }
    this.files.set(p, text);
    this.writes.push(p);
    outputs.push(text);
  };
  window() {
    const r = parseLog(this.files.get(WINDOW)!);
    if (!r.ok) throw new Error('window invalid: ' + r.why);
    return r.log;
  }
}

interface Call { url: string; init: any }
function answering(status: number, body: string) {
  const calls: Call[] = [];
  const fetch = async (url: string, init: any) => {
    calls.push({ url, init });
    return new Response(body, { status, headers: { 'content-type': body.startsWith('{') ? 'application/json' : 'text/html' } });
  };
  return { calls, fetch };
}
function failing(error: unknown) {
  const calls: Call[] = [];
  const fetch = async (url: string, init: any) => {
    calls.push({ url, init });
    throw error;
  };
  return { calls, fetch };
}

async function job(mem: Mem, at: number, fetch: unknown, extra: Record<string, string> = {}) {
  const printed: string[] = [];
  mem.writes = [];
  mem.files.delete(MSG); // a fresh runner has no message file
  const args = { '--data': DATA, '--prev-run': '', '--repo-size-kb': '', '--message-file': MSG, '--now': iso(at)!, ...extra };
  const code = await main(Object.entries(args).flat(), {
    fetch, now: () => 0, readFile: mem.readFile, writeFile: mem.writeFile, print: (s: string) => { printed.push(s); outputs.push(s); },
  });
  return { code, printed, msg: mem.files.get(MSG)?.trimEnd() ?? null, wrote: [...mem.writes] };
}

describe('main(): the request', () => {
  it('sends one GET to the app URL with the exact User-Agent and Accept, and writes the base on the first run', async () => {
    const mem = new Mem();
    const net = answering(200, SEED);
    const r = await job(mem, T(0), net.fetch, { '--repo-size-kb': '5120' });
    expect(r.code).toBe(0);
    expect(net.calls.length).toBe(1);
    const { url, init } = net.calls[0];
    expect(url).toBe(WL_URL);
    expect(WL_URL).toBe('https://www.wienerlinien.at/ogd_realtime/trafficInfoList?name=stoerunglang&name=stoerungkurz&name=aufzugsinfo&name=fahrtreppeninfo');
    expect(init.method ?? 'GET').toBe('GET');
    expect(init.headers).toEqual({ 'User-Agent': 'OeffiSpotti/1.0.0 (+https://github.com/Memes4Phil/oeffi-spotti)', Accept: 'application/json' });
    expect(USER_AGENT).toBe(`OeffiSpotti/${JOB_VERSION} (+https://github.com/Memes4Phil/oeffi-spotti)`);
    expect(init.signal).toBeInstanceOf(AbortSignal);
    expect(r.wrote).toEqual([WINDOW, MSG]);
    expect(r.msg).toBe('wl 21:25 base, 64 items');
    const log = mem.window();
    expect(log.polls.map((p) => [p.reason, p.n, p.http, p.bytes])).toEqual([['base', 64, 200, Buffer.byteLength(SEED)]]);
    expect(log.writtenAt).toBe(iso(T(0)));
    expect(log.attribution).toBe('Datenquelle: Stadt Wien – data.wien.gv.at');
    expect(log.license).toBe('CC BY 4.0');
    expect(log.job).toEqual({ version: '1.0.0', userAgent: USER_AGENT, cron: '3-58/5 * * * *', heartbeatMs: 600_000, repoSizeKb: 5120, error: null });
  });
});

describe('main(): what is recorded and written', () => {
  const mem = new Mem();

  it('a change', async () => {
    await job(mem, T(0), answering(200, SEED).fetch);
    const r = await job(mem, T(1), answering(200, GONE1).fetch, { '--repo-size-kb': '9999' });
    expect([r.code, r.msg]).toEqual([0, 'wl 21:30 +0 ~0 -1, 63 items']);
    expect(mem.window().polls.at(-1)).toMatchObject({ reason: 'change', n: 63, set: [] });
    expect(mem.window().polls.at(-1)!.gone.length).toBe(1);
    expect(mem.window().job!.repoSizeKb).toBe(null); // set on the first write and on a roll only
  });

  it('the confirmation of a gone item', async () => {
    const r = await job(mem, T(2), answering(200, GONE1).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 21:35 unchanged (confirms 1 gone)']);
  });

  it('unchanged: nothing is written', async () => {
    const before = mem.files.get(WINDOW);
    const r = await job(mem, T(3), answering(200, GONE1).fetch);
    expect([r.code, r.msg, r.wrote]).toEqual([0, null, []]);
    expect(r.printed.at(-1)).toBe('unchanged');
    expect(mem.files.get(WINDOW)).toBe(before);
  });

  it('a heartbeat 10 minutes after the newest recorded poll', async () => {
    const r = await job(mem, T(4), answering(200, GONE1).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 21:45 unchanged (heartbeat)']);
  });

  it('a refusal (mc_316), recorded without items', async () => {
    const r = await job(mem, T(5), answering(200, MC316).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 21:50 refused mc_316']);
    expect(mem.window().polls.at(-1)).toMatchObject({ outcome: 'REFUSED', why: 'mc_316', reason: 'failure', n: null, set: [], http: 200 });
  });

  it('an HTML page instead of JSON: non_json with the anomaly html_answer, also behind an HTTP error', async () => {
    let r = await job(mem, T(6), answering(200, HTML).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 21:55 refused non_json']);
    expect(mem.window().polls.at(-1)).toMatchObject({ outcome: 'REFUSED', why: 'non_json', anomalies: ['html_answer'] });
    // two failures in a row: the next run 5 minutes later backs off (10 minutes after the last failure)
    const net = answering(200, SEED);
    r = await job(mem, T(7), net.fetch);
    expect([r.code, r.msg, r.wrote, net.calls.length]).toEqual([0, null, [], 0]);
    expect(r.printed).toEqual(['skip: backoff until 22:05:00']);
    r = await job(mem, T(8), answering(403, HTML).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 22:05 refused http_403']);
    expect(mem.window().polls.at(-1)).toMatchObject({ why: 'http_403', http: 403, anomalies: ['html_answer'] });
  });

  it('a recovery after the failures', async () => {
    // three failures in a row: 20 minutes after the last one
    const r = await job(mem, T(12), answering(200, GONE1).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 22:25 unchanged (recovery)']);
  });
});

describe('main(): no answer', () => {
  it('a timeout is NO_ANSWER timeout', async () => {
    const mem = new Mem();
    const r = await job(mem, T(0), failing(new DOMException('The operation was aborted due to timeout', 'TimeoutError')).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 21:25 no answer timeout']);
    expect(mem.window().polls[0]).toMatchObject({ outcome: 'NO_ANSWER', why: 'timeout', http: null, bytes: null });
  });

  it('a network error gives its system code, else fetch_failed', async () => {
    const mem = new Mem();
    let r = await job(mem, T(0), failing(new TypeError('fetch failed', { cause: Object.assign(new Error('getaddrinfo'), { code: 'ENOTFOUND' }) })).fetch);
    expect(r.msg).toBe('wl 21:25 no answer ENOTFOUND');
    r = await job(mem, T(1), failing(new TypeError('fetch failed')).fetch);
    expect(r.msg).toBe('wl 21:30 no answer fetch_failed');
    r = await job(mem, T(2), failing(Object.assign(new Error('x'), { code: 'not a code' })).fetch);
    expect(r.code).toBe(0); // backoff after two failures: no third request yet
    expect(r.printed).toEqual(['skip: backoff until 21:40:00']);
  });
});

describe('main(): spacing', () => {
  it('sends nothing within 4 minutes of the newest recorded poll', async () => {
    const mem = new Mem();
    await job(mem, T(0), answering(200, SEED).fetch);
    const net = answering(200, GONE1);
    const r = await job(mem, T(0) + 3 * MIN, net.fetch);
    expect([r.code, r.wrote, net.calls.length]).toEqual([0, [], 0]);
    expect(r.printed).toEqual(['skip: spacing until 21:29:00']);
  });

  it('sends nothing within 4 minutes of the start of the previous completed run', async () => {
    const mem = new Mem();
    await job(mem, T(0), answering(200, SEED).fetch);
    const net = answering(200, GONE1);
    const r = await job(mem, T(2), net.fetch, { '--prev-run': new Date(T(2) - 2 * MIN).toISOString() });
    expect([r.code, r.wrote, net.calls.length]).toEqual([0, [], 0]);
    expect(r.printed[0]).toMatch(/^skip: spacing until /);
    // an unreadable previous run counts as unknown
    const r2 = await job(mem, T(2), net.fetch, { '--prev-run': 'gh: HTTP 502' });
    expect([r2.code, net.calls.length]).toEqual([0, 1]);
  });
});

describe('main(): the window as read', () => {
  it('an invalid window stops the job without writing (exit 1)', async () => {
    for (const bad of ['{"schema":1', JSON.stringify({ schema: 2 }), '{"schema":1,"source":"wl"}']) {
      const mem = new Mem();
      mem.files.set(WINDOW, bad);
      const net = answering(200, SEED);
      const r = await job(mem, T(0), net.fetch);
      expect([r.code, r.wrote, net.calls.length]).toEqual([1, [], 0]);
      expect(r.printed[0]).toMatch(/^read_window: (non_json|schema_2|shape:)/);
    }
  });

  it('a window of another source stops the job', async () => {
    const mem = new Mem();
    mem.files.set(WINDOW, JSON.stringify(emptyLog('oebb', 'oebb.HimSearch')));
    const r = await job(mem, T(0), answering(200, SEED).fetch);
    expect([r.code, r.wrote]).toEqual([1, []]);
  });

  it('the roll sets the repository size, and the message names the new window', async () => {
    const mem = new Mem();
    let log = emptyLog('wl', 'wl.trafficInfoList');
    const read = readWl(SEED);
    if (read.outcome !== 'OK') throw new Error('seed not OK');
    const d = (at: number, items: typeof read.items) => ({ at, outcome: 'OK', why: '', items, capped: false, http: 200, bytes: 1, ms: 1, anomalies: [] });
    log = recordPoll(log, d(Date.parse('2026-12-11T20:00:00+01:00'), read.items) as never, JOB_POLICY).log;
    log = recordPoll(log, d(Date.parse('2026-12-12T03:05:00+01:00'), read.items.slice(1)) as never, JOB_POLICY).log;
    mem.files.set(WINDOW, JSON.stringify({ ...log, job: { version: '0.9.0', userAgent: 'x', cron: 'y', heartbeatMs: 1, repoSizeKb: 100, error: null } }));
    const r = await job(mem, Date.parse('2026-12-13T03:05:00+01:00'), answering(200, GONE1).fetch, { '--repo-size-kb': '4321' });
    expect(r.code).toBe(0);
    expect(r.msg).toMatch(/^wl 03:05 \+\d+ ~\d+ -\d+, 63 items; window from 12\.12\. 03:05, \d+ KB$/);
    const w = mem.window();
    expect(w.polls[0]).toMatchObject({ at: '2026-12-12T03:05:00.000+01:00', reason: 'base' });
    expect(w.job).toMatchObject({ version: JOB_VERSION, repoSizeKb: 4321 });
  });
});

describe('main(): an error of the job itself', () => {
  it('is written into the window once (exit 1), then repeats exit 0 without writing, and a good run clears it', async () => {
    const mem = new Mem();
    await job(mem, T(0), answering(200, SEED).fetch);
    const good = mem.window();

    mem.failWrites = 1;
    let r = await job(mem, T(1), answering(200, GONE1).fetch);
    expect(r.code).toBe(1);
    expect(r.msg).toBe('wl 21:30 job error job_error:write');
    let w = mem.window();
    expect(w.job!.error).toEqual({ token: 'job_error:write', at: iso(T(1)) });
    expect(w.polls).toEqual(good.polls); // the old log, nothing new recorded

    mem.failWrites = 1;
    const before = mem.files.get(WINDOW);
    r = await job(mem, T(2), answering(200, GONE1).fetch);
    expect([r.code, r.msg, r.wrote]).toEqual([0, null, []]);
    expect(mem.files.get(WINDOW)).toBe(before);

    r = await job(mem, T(3), answering(200, GONE1).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 21:40 +0 ~0 -1, 63 items; job error cleared']);
    w = mem.window();
    expect(w.job!.error).toBe(null);

    // an unchanged answer still clears an old error
    mem.files.set(WINDOW, JSON.stringify({ ...w, job: { ...w.job, error: { token: 'job_error:roll', at: iso(T(3)) } } }));
    r = await job(mem, T(4), answering(200, GONE1).fetch);
    expect([r.code, r.msg]).toEqual([0, 'wl 21:45 unchanged (confirms 1 gone); job error cleared']);
  });
});

describe('main(): usage', () => {
  it('rejects unknown options and a missing --data', async () => {
    const printed: string[] = [];
    const print = (s: string) => printed.push(s);
    expect(await main(['--dat', 'x'], { print })).toBe(2);
    expect(await main(['--now', '2026-12-12T21:25:00+01:00'], { print })).toBe(2);
    expect(await main(['--data', 'x', '--now', 'yesterday'], { print })).toBe(2);
    expect(printed.every((s) => s.startsWith('usage: '))).toBe(true);
  });
});

describe('commitMessage', () => {
  const at = Date.parse('2026-12-13T17:05:00+01:00');
  const logWith = (...polls: object[]) => ({ polls });
  it('says time and counts only', () => {
    expect(commitMessage({ record: { recorded: true, reason: 'change', appeared: 2, changed: 1, gone: 3, log: logWith({ n: 64 }) } }, at)).toBe('wl 17:05 +2 ~1 -3, 64 items');
    expect(commitMessage({ record: { recorded: true, reason: 'heartbeat', log: logWith({}) } }, at + 10 * MIN)).toBe('wl 17:15 unchanged (heartbeat)');
    expect(commitMessage({ record: { recorded: true, reason: 'confirm', log: logWith({ gone: ['a', 'b', 'c'] }, {}) } }, at + 15 * MIN)).toBe('wl 17:20 unchanged (confirms 3 gone)');
    expect(commitMessage({ record: { recorded: true, reason: 'failure', log: logWith({ outcome: 'REFUSED', why: 'mc_316' }) } }, at + 20 * MIN)).toBe('wl 17:25 refused mc_316');
    expect(commitMessage({ record: { recorded: false }, rolled: true, from: Date.parse('2026-12-12T03:00:00+01:00'), bytes: 412 * 1024 }, Date.parse('2026-12-13T03:05:00+01:00')))
      .toBe('wl 03:05 window from 12.12. 03:00, 412 KB');
    expect(commitMessage({ error: 'job_error:record' }, at + 25 * MIN)).toBe('wl 17:30 job error job_error:record');
  });
});

describe('the script as a process, offline', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'snapshot-run-'));
  afterAll(() => fs.rmSync(tmp, { recursive: true, force: true }));

  it('writes a valid window from a recorded body, and skips at once on a second start', () => {
    const script = path.join(ROOT, 'tools', 'snapshot', 'run.mjs');
    const body = path.join(PHONE, '20261212T212318-484-seed.json');
    const data = path.join(tmp, 'data'), msg = path.join(tmp, 'msg.txt');
    const args = ['--data', data, '--body', body, '--now', '2026-12-12T21:23:18+01:00', '--prev-run', '', '--repo-size-kb', '', '--message-file', msg];
    const first = spawnSync(process.execPath, [script, ...args], { encoding: 'utf8', timeout: 60_000 });
    outputs.push(first.stdout, first.stderr);
    expect([first.status, first.stderr]).toEqual([0, '']);
    expect(fs.readFileSync(msg, 'utf8')).toBe('wl 21:23 base, 64 items\n');
    const text = fs.readFileSync(path.join(data, 'wl', 'window.json'), 'utf8');
    outputs.push(text);
    const log = parseLog(text);
    expect(log.ok).toBe(true);
    if (log.ok) expect(log.log.polls.map((p) => [p.at, p.reason, p.n])).toEqual([['2026-12-12T21:23:18.000+01:00', 'base', 64]]);
    fs.rmSync(msg);
    const second = spawnSync(process.execPath, [script, ...args], { encoding: 'utf8', timeout: 60_000 });
    expect([second.status, second.stdout.trim()]).toEqual([0, 'skip: spacing until 21:27:18']);
    expect(fs.existsSync(msg)).toBe(false);
    expect(fs.readFileSync(path.join(data, 'wl', 'window.json'), 'utf8')).toBe(text);
  });
});

describe('nothing from ÖBB', () => {
  it('no output of the job names an ÖBB message or the ÖBB timetable server', () => {
    expect(outputs.length).toBeGreaterThan(30);
    const markers = [['HIM_', 'FREETEXT_'], ['fahrplan', '.oebb.at']].map(([a, b]) => a + b);
    expect(outputs.filter((o) => markers.some((m) => o.includes(m))).length).toBe(0);
    const source = fs.readFileSync(path.join(ROOT, 'tools', 'snapshot', 'run.mjs'), 'utf8');
    expect(markers.some((m) => source.includes(m))).toBe(false);
  });
});
