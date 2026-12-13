import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { readWl } from '../../../tools/golden/engine.mjs';
import { emptyLog, JOB_POLICY, recordPoll, serializeLog } from '../../../tools/snapshot/log.mjs';
import { fetchWindow, MAX_BACKOFF_MS, RELOAD_MS, reloadDelay, SNAPSHOT_TIMEOUT_MS, SnapshotSource, VISIBLE_RELOAD_MS } from './snapshot';
import { fakeFetch, ManualClock } from './testFakes';

const PHONE = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'fixtures', 'raw', '20261212T2123-phone', 'wl');
const T0 = Date.parse('2026-12-12T21:30:00+01:00');
const URL_ = 'https://raw.githubusercontent.com/Memes4Phil/oeffi-spotti/data/wl/window.json';

function windowText(files = 1): string {
  let log = emptyLog('wl', 'wl.trafficInfoList');
  const names = fs.readdirSync(PHONE).filter((f) => f.endsWith('.json')).sort().slice(0, files);
  names.forEach((f, i) => {
    const r = readWl(fs.readFileSync(path.join(PHONE, f), 'utf8'));
    if (r.outcome !== 'OK') throw new Error('fixture not OK');
    log = recordPoll(log, { at: T0 + i * 300_000, outcome: 'OK', why: '', items: r.items, capped: false, http: 200, bytes: null, ms: null, anomalies: [] }, JOB_POLICY).log;
  });
  return serializeLog(log);
}

const text1 = windowText(1);
const text2 = windowText(2);

function setup(handler: Parameters<typeof fakeFetch>[0]) {
  const clock = new ManualClock(T0);
  const f = fakeFetch(handler, clock.now);
  return { clock, f, deps: { fetch: f, now: clock.now, timers: clock.timers } };
}

describe('fetchWindow', () => {
  it('200: parses and validates the window; asks with no-cache and CORS, nothing else', async () => {
    const { f, deps } = setup(() => new Response(text1, { status: 200 }));
    const r = await fetchWindow(URL_, 'no-cache', deps, null);
    expect(r.ok).toBe(true);
    if (!r.ok) return;
    expect(r.unchanged).toBe(false);
    expect(r.log?.source).toBe('wl');
    expect(r.log?.polls.length).toBe(1);
    expect(r.bytes).toBe(new TextEncoder().encode(text1).length);
    expect(f.calls.length).toBe(1);
    const init = f.calls[0].init!;
    expect([init.cache, init.mode, init.method, init.headers, init.body]).toEqual(['no-cache', 'cors', undefined, undefined, undefined]);
  });

  it('304, or the same text again, is unchanged', async () => {
    const a = setup(() => new Response(null, { status: 304 }));
    const r = await fetchWindow(URL_, 'no-cache', a.deps, text1);
    expect(r.ok && r.unchanged).toBe(true);
    const b = setup(() => new Response(text1, { status: 200 }));
    const s = await fetchWindow(URL_, 'no-cache', b.deps, text1);
    expect(s.ok && s.unchanged).toBe(true);
    // a 304 without a window in hand is a failure
    const c = setup(() => new Response(null, { status: 304 }));
    expect(await fetchWindow(URL_, 'no-cache', c.deps, null)).toMatchObject({ ok: false, why: 'http_304' });
  });

  it('HTTP errors give http_<n>', async () => {
    for (const status of [404, 429, 500]) {
      const { deps } = setup(() => new Response('no', { status }));
      expect(await fetchWindow(URL_, 'no-cache', deps, null)).toMatchObject({ ok: false, why: 'http_' + status, offline: false });
    }
  });

  it('an invalid window gives the validator\'s token; a newer schema gives schema_<n>', async () => {
    const cases: [string, string][] = [
      ['<html>nope</html>', 'non_json'],
      ['{"schema":1}', 'shape:'],
      [text1.replace('"schema":1', '"schema":2'), 'schema_2'],
      [text1.replace('"source":"wl","feed":"wl.trafficInfoList"', '"source":"oebb","feed":"oebb.HimSearch"'), 'shape:source'],
    ];
    for (const [body, why] of cases) {
      const { deps } = setup(() => new Response(body, { status: 200 }));
      const r = await fetchWindow(URL_, 'no-cache', deps, null);
      expect(r.ok).toBe(false);
      if (!r.ok) expect(r.why.startsWith(why)).toBe(true);
    }
  });

  it('a network error is "network", no answer within 20 s is "timeout"; both look offline', async () => {
    const a = setup(() => new TypeError('Failed to fetch'));
    expect(await fetchWindow(URL_, 'no-cache', a.deps, null)).toMatchObject({ ok: false, why: 'network', offline: true });
    const b = setup(() => 'hang');
    const p = fetchWindow(URL_, 'no-cache', b.deps, null);
    await b.clock.advance(SNAPSHOT_TIMEOUT_MS);
    expect(await p).toMatchObject({ ok: false, why: 'timeout', offline: true });
    expect(b.clock.pending()).toBe(0);
  });
});

describe('SnapshotSource', () => {
  it('keeps the newest good window and counts failures; the interval doubles up to 15 min', async () => {
    expect([reloadDelay(0), reloadDelay(1), reloadDelay(2), reloadDelay(3), reloadDelay(9)]).toEqual([RELOAD_MS, 300_000, 600_000, MAX_BACKOFF_MS, MAX_BACKOFF_MS]);
    let answer: () => Response = () => new Response(text1, { status: 200 });
    const { clock, f, deps } = setup(() => answer());
    const s = new SnapshotSource(URL_, deps);
    expect(s.allowedAt()).toBe(-Infinity);
    await s.load();
    expect(s.loadedAt).toBe(T0);
    expect(s.networkOkAt).toBe(T0);
    expect(s.dueAt()).toBe(T0 + RELOAD_MS);
    expect(s.allowedAt()).toBe(T0 + VISIBLE_RELOAD_MS);

    answer = () => new Response('slow down', { status: 429 });
    clock.jump(T0 + RELOAD_MS);
    await s.load();
    expect(s.loadError).toBe('http_429');
    expect(s.fails).toBe(1);
    expect(s.log?.polls.length).toBe(1);          // the window in hand stays
    expect(s.loadedAt).toBe(T0);
    expect(s.dueAt()).toBe(T0 + RELOAD_MS + 300_000);
    expect(s.allowedAt()).toBe(s.dueAt());        // no early reload while backing off
    // an HTTP error is never retried from the cache at once: one request per attempt
    expect(f.calls.length).toBe(2);

    clock.jump(s.dueAt());
    await s.load();
    expect(s.fails).toBe(2);
    expect(s.dueAt() - clock.now()).toBe(600_000);

    answer = () => new Response(text2, { status: 200 });
    clock.jump(s.dueAt());
    await s.load();
    expect(s.fails).toBe(0);
    expect(s.loadError).toBeNull();
    expect(s.log?.polls.length).toBe(2);
    expect(s.dueAt() - clock.now()).toBe(RELOAD_MS);
  });

  it('offline fallback: after a network failure without a window it reads the browser cache once (force-cache)', async () => {
    const { f, deps } = setup((_url, init) => (init?.cache === 'force-cache' ? new Response(text1, { status: 200 }) : new TypeError('offline')));
    const s = new SnapshotSource(URL_, deps);
    const r = await s.load();
    expect(r.ok).toBe(true);
    expect(f.calls.map((c) => c.init?.cache)).toEqual(['no-cache', 'force-cache']);
    expect(s.fromCache).toBe(true);
    expect(s.networkOkAt).toBeNull();            // a cached copy proves nothing about the network
    expect(s.log?.polls.length).toBe(1);
  });

  it('no cache fallback when a window is already held, and none after an HTTP error', async () => {
    let n = 0;
    const { f, deps } = setup(() => (n++ === 0 ? new Response(text1, { status: 200 }) : new TypeError('offline')));
    const s = new SnapshotSource(URL_, deps);
    await s.load();
    await s.load();
    expect(f.calls.map((c) => c.init?.cache)).toEqual(['no-cache', 'no-cache']);
    expect(s.loadError).toBe('network');
    const b = setup(() => new Response('gone', { status: 404 }));
    const t = new SnapshotSource(URL_, b.deps);
    await t.load();
    expect(b.f.calls.length).toBe(1);
    expect(t.loadError).toBe('http_404');
    expect(t.loadedAt).toBeNull();
  });

  it('offline from the start goes to the cache directly', async () => {
    const { f, deps } = setup(() => new Response(text1, { status: 200 }));
    const s = new SnapshotSource(URL_, deps);
    await s.load(false);
    expect(f.calls.map((c) => c.init?.cache)).toEqual(['force-cache']);
    expect(s.fromCache).toBe(true);
  });

  it('an older copy from another CDN edge never rolls the window back; the load still counts as good', async () => {
    let body = text2;
    const { clock, f, deps } = setup(() => new Response(body, { status: 200 }));
    const s = new SnapshotSource(URL_, deps);
    await s.load();
    const held = s.log;
    expect(held?.polls.length).toBe(2);
    body = text1;                                 // the previous file, still cached at another edge
    clock.jump(T0 + RELOAD_MS);
    const r = await s.load();
    expect(r.ok && !r.unchanged).toBe(true);
    expect(s.log).toBe(held);
    expect(s.text).toBe(text2);
    expect([s.loadedAt, s.networkOkAt, s.fails, s.loadError]).toEqual([T0 + RELOAD_MS, T0 + RELOAD_MS, 0, null]);
    body = text2;
    clock.jump(T0 + 2 * RELOAD_MS);
    expect(await s.load()).toMatchObject({ ok: true, unchanged: true });
    expect(s.log).toBe(held);
    expect(f.calls.length).toBe(3);
  });

  it('concurrent loads share one request', async () => {
    const { f, deps } = setup(() => new Response(text1, { status: 200 }));
    const s = new SnapshotSource(URL_, deps);
    await Promise.all([s.load(), s.load(), s.load()]);
    expect(f.calls.length).toBe(1);
  });
});
