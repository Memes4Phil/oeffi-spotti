import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { buildHimSearchRequest, OEBB_CONFIG_URL, OEBB_GATE_URL, RECORDED_CONFIG } from './hafas';
import { LocalLog } from './localLog';
import { CONFIG_EARLY_MS, CONFIG_EVERY_MS, LOCK_NAME, PEER_OK_MS, pollOnce, readConfig, type OebbDeps, type PollResult } from './oebbClient';
import { CALL_TIMEOUT_MS, readGate, writeGate } from './oebbGate';
import { KEYS, Store } from './storage';
import { fakeFetch, FakeLocks, json, ManualClock, StorageHub, type FakeAnswer } from './testFakes';

const SYN = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'fixtures', 'synthetic', 'him');
const syn = (name: string) => fs.readFileSync(path.join(SYN, name + '.json'), 'utf8');
const T0 = Date.parse('2026-12-13T14:00:00+01:00');
const MIN = 60_000;
const CONFIG_JS = 'x={hciVersion:"1.89",hciExt:"OEBB.15",hciAuth:{type:"AID",aid:"liveAid123"}}';

/** A synthetic answer with `n` messages (hids from 9 100 000 up, never a real id). */
function manyMessages(n: number): string {
  const j = JSON.parse(syn('base'));
  const m0 = j.svcResL[0].res.msgL[0];
  j.svcResL[0].res.msgL = Array.from({ length: n }, (_, i) => ({ ...m0, hid: 'HIM_FREETEXT_' + (9_100_000 + i) }));
  return JSON.stringify(j);
}

type Gate = (n: number) => FakeAnswer;

function browser(gate: Gate = () => json(syn('base')), config: () => FakeAnswer = () => new Response(CONFIG_JS, { status: 200 })) {
  const clock = new ManualClock(T0);
  const hub = new StorageHub();
  const locks = new FakeLocks();
  let gateN = 0;
  const f = fakeFetch((url) => (url === OEBB_CONFIG_URL ? config() : url === OEBB_GATE_URL ? gate(++gateN) : new Error('unexpected ' + url)), clock.now);
  const tab = (o: { online?: () => boolean; peerOkAt?: () => number | null; rng?: () => number; noLocks?: boolean } = {}) => {
    const t = hub.tab();
    const store = new Store(t.storage);
    const log = new LocalLog(store, clock.now);
    const deps: OebbDeps = {
      fetch: f, now: clock.now, store, locks: o.noLocks ? null : locks.manager(), timers: clock.timers,
      rng: o.rng ?? (() => 0.5), online: o.online ?? (() => true), peerOkAt: o.peerOkAt ?? (() => null),
    };
    return { store, log, deps, poll: (): Promise<PollResult> => pollOnce(deps, log) };
  };
  const gateCalls = () => f.calls.filter((c) => c.url === OEBB_GATE_URL);
  const configCalls = () => f.calls.filter((c) => c.url === OEBB_CONFIG_URL);
  return { clock, hub, locks, f, tab, gateCalls, configCalls };
}

describe('the request', () => {
  it('first reads the config once, then POSTs HimSearch with only Content-Type, the app body and the live values', async () => {
    const b = browser();
    const a = b.tab();
    const r = await a.poll();
    expect(r.sent).toBe(true);
    expect(b.f.calls.map((c) => c.url)).toEqual([OEBB_CONFIG_URL, OEBB_GATE_URL]);
    const cfgInit = b.configCalls()[0].init!;
    expect([cfgInit.method, cfgInit.body, cfgInit.headers, cfgInit.cache, cfgInit.mode]).toEqual([undefined, undefined, undefined, 'no-store', 'cors']);
    const init = b.gateCalls()[0].init!;
    expect(init.method).toBe('POST');
    expect(init.headers).toEqual({ 'Content-Type': 'application/json' });
    expect(init.mode).toBe('cors');
    expect(init.cache).toBe('no-store');
    expect(init.credentials).toBeUndefined();
    expect(Object.keys(init).sort()).toEqual(['body', 'cache', 'headers', 'method', 'mode', 'signal']);
    expect(init.body).toBe(buildHimSearchRequest({ aid: 'liveAid123', hciVersion: '1.89', hciExt: 'OEBB.15' }, T0));
    expect(readConfig(a.store)).toEqual({ aid: 'liveAid123', hciVersion: '1.89', hciExt: 'OEBB.15', readAt: T0, from: 'live', triedAt: T0 });
  });

  it('with an unreadable config uses the recorded values and does not try again within 24 h', async () => {
    const b = browser(undefined, () => new Response('nothing here', { status: 200 }));
    const a = b.tab();
    await a.poll();
    expect(b.gateCalls()[0].init!.body).toBe(buildHimSearchRequest(RECORDED_CONFIG, T0));
    expect(readConfig(a.store)).toMatchObject({ from: 'recorded', readAt: null, triedAt: T0 });
    for (let i = 1; i <= 10; i++) {
      b.clock.jump(T0 + i * 2 * MIN);
      await a.poll();
    }
    expect(b.configCalls().length).toBe(1);
    b.clock.jump(T0 + CONFIG_EVERY_MS);
    await a.poll();
    expect(b.configCalls().length).toBe(2);
  });

  it('the config is read once per 24 h; after an err_* refusal early, at most once an hour', async () => {
    let refuse = false;
    const b = browser(() => (refuse ? json('{"err":"AUTH","svcResL":[]}') : json(syn('base'))));
    const a = b.tab();
    await a.poll();
    expect(b.configCalls().length).toBe(1);
    refuse = true;
    // refusals back off 2, 4, 8, 15 min; the early config read waits for the hour
    let t = T0;
    for (let i = 0; i < 9; i++) {
      t = Math.max(readGate(a.store, t).nextAt, t + MIN);
      b.clock.jump(t);
      await a.poll();
    }
    const at = b.configCalls().map((c) => c.at);
    expect(at.length).toBe(2);
    expect(at[1] - at[0]).toBeGreaterThanOrEqual(CONFIG_EARLY_MS);
    expect(at[1] - at[0]).toBeLessThan(CONFIG_EVERY_MS);
  });
});

describe('classification (website.md 4.5)', () => {
  async function one(gate: Gate, o: { peerOkAt?: number | null; online?: boolean } = {}) {
    const b = browser(gate);
    const a = b.tab({ peerOkAt: () => o.peerOkAt ?? null, online: () => o.online ?? true });
    const p = a.poll();
    await b.clock.advance(CALL_TIMEOUT_MS + 1);
    const r = await p;
    return { r, a, b };
  }
  const outcome = (x: { a: { log: LocalLog } }) => x.a.log.log.polls.map((p) => [p.outcome, p.why]);

  it('HTTP 200: readHim decides', async () => {
    const good = await one(() => json(syn('base')));
    expect(outcome(good)).toEqual([['OK', '']]);
    expect(good.r.sent && good.r.gate).toBe('ok');
    expect(outcome(await one(() => json('{"err":"AUTH"}')))).toEqual([['REFUSED', 'err_AUTH']]);
    expect(outcome(await one(() => json('{"err":"OK","svcResL":[{"err":"PARAMETER"}]}')))).toEqual([['REFUSED', 'svc_PARAMETER']]);
    expect(outcome(await one(() => new Response('<html>blocked</html>', { status: 200 })))).toEqual([['REFUSED', 'non_json']]);
  });

  it('HTTP 200 that the reader cannot read: REFUSED read_error, never a network failure or a block', async () => {
    const j = JSON.parse(syn('base'));
    j.svcResL[0].res.msgL[0].edgeRefL = 'not a list';
    const bad = () => json(JSON.stringify(j));
    for (const peerOkAt of [null, T0 - 30_000]) {
      const x = await one(bad, { peerOkAt });
      expect(outcome(x)).toEqual([['REFUSED', 'read_error']]);
      expect(x.r.sent && x.r.gate).toBe('refused');
      expect(x.r.sent && x.r.blocked).toBe(false);
      expect(x.a.log.log.polls[0].http).toBe(200);
    }
  });

  it('a full answer (maxNum messages) is OK but capped, which the reducer reads as PARTIAL', async () => {
    const x = await one(() => json(manyMessages(100)));
    expect(x.a.log.log.polls[0]).toMatchObject({ outcome: 'OK', capped: true, n: 100 });
    const y = await one(() => json(manyMessages(99)));
    expect(y.a.log.log.polls[0].capped).toBe(false);
  });

  it('HTTP other than 200: http_<n>', async () => {
    const x = await one(() => new Response('', { status: 503 }));
    expect(outcome(x)).toEqual([['REFUSED', 'http_503']]);
    expect(x.a.log.log.polls[0].http).toBe(503);
  });

  it('no answer within 20 s: timeout, or timeout_wl_ok when the window loaded within 2 min', async () => {
    expect(outcome(await one(() => 'hang'))).toEqual([['NO_ANSWER', 'timeout']]);
    expect(outcome(await one(() => 'hang', { peerOkAt: T0 - PEER_OK_MS + CALL_TIMEOUT_MS }))).toEqual([['REFUSED', 'timeout_wl_ok']]);
    expect(outcome(await one(() => 'hang', { peerOkAt: T0 - 10 * MIN }))).toEqual([['NO_ANSWER', 'timeout']]);
  });

  it('a TypeError while online: fetch_failed, or blocked_wl_ok when the window loaded within 2 min', async () => {
    expect(outcome(await one(() => new TypeError('Failed to fetch')))).toEqual([['NO_ANSWER', 'fetch_failed']]);
    expect(outcome(await one(() => new TypeError('Failed to fetch'), { peerOkAt: T0 - 30_000 }))).toEqual([['REFUSED', 'blocked_wl_ok']]);
  });

  it('offline: not sent, not recorded', async () => {
    const x = await one(() => json(syn('base')), { online: false });
    expect(x.r).toMatchObject({ sent: false, reason: 'offline' });
    expect(x.b.f.calls.length).toBe(0);
    expect(x.a.log.log.polls).toEqual([]);
  });

  it('three blocked refusals in a row make BLOCKED: then every 15 min', async () => {
    const b = browser(() => new TypeError('Failed to fetch'));
    const a = b.tab({ peerOkAt: () => b.clock.now() - 1_000 });
    const gaps: number[] = [];
    let last = T0;
    for (let i = 0; i < 4; i++) {
      const r = await a.poll();
      expect(r.sent).toBe(true);
      if (r.sent) {
        gaps.push(r.nextAt - last);
        expect(r.blocked).toBe(i >= 2);
      }
      last = r.nextAt;
      b.clock.jump(r.nextAt);
    }
    expect(gaps).toEqual([2 * MIN, 4 * MIN, 15 * MIN, 15 * MIN]);
  });
});

describe('one call per minute, across tabs and reloads (website.md 4.4)', () => {
  it('two tabs on one storage and lock: at most one request per minute, never two at once', async () => {
    const b = browser();
    const tabs = [b.tab(), b.tab()];
    // both try at the same instant
    const both = await Promise.all(tabs.map((t) => t.poll()));
    expect(both.filter((r) => r.sent).length).toBe(1);
    expect(both.find((r) => !r.sent)).toMatchObject({ sent: false, reason: 'busy' });
    // then both try every 5 s for 10 minutes
    for (let s = 5; s <= 600; s += 5) {
      b.clock.jump(T0 + s * 1000);
      await Promise.all(tabs.map((t) => t.poll()));
    }
    const at = b.gateCalls().map((c) => c.at);
    expect(at.length).toBe(11);
    for (let i = 1; i < at.length; i++) expect(at[i] - at[i - 1]).toBeGreaterThanOrEqual(MIN);
    // the log holds every request once, whichever tab made it
    expect(tabs[0].log.sync() || true).toBe(true);
    expect(tabs[0].log.log.polls.length).toBe(11);
  });

  it('a second tab while a request is running sends nothing: the lock is held', async () => {
    const b = browser(() => 'hang');
    const a = b.tab();
    const c = b.tab();
    const p = a.poll();
    await b.clock.advance(1_000);
    expect(b.locks.held.has(LOCK_NAME)).toBe(true);
    expect(await c.poll()).toMatchObject({ sent: false, reason: 'busy' });
    await b.clock.advance(CALL_TIMEOUT_MS);
    await p;
    expect(b.gateCalls().length).toBe(1);
  });

  it('a reload within 60 s sends nothing; after 60 s it does', async () => {
    const b = browser();
    await b.tab().poll();
    b.clock.jump(T0 + 59_999);
    const reloaded = b.tab();
    expect(await reloaded.poll()).toMatchObject({ sent: false, reason: 'gate', nextAt: T0 + MIN });
    b.clock.jump(T0 + MIN);
    expect((await reloaded.poll()).sent).toBe(true);
    expect(b.gateCalls().length).toBe(2);
  });

  it('a tab that died mid-call leaves the write-ahead stamp: the gate stays shut', async () => {
    const b = browser(() => 'hang');
    const a = b.tab();
    void a.poll();
    await b.clock.advance(1_000);
    // the tab is gone (its sequence never finishes); a reload sees the stamp written before the request
    const g = readGate(b.tab().store, b.clock.now());
    expect(g.nextAt).toBeGreaterThanOrEqual(T0 + CALL_TIMEOUT_MS + MIN);
  });

  it('backoff survives a reload', async () => {
    const b = browser(() => new Response('', { status: 429 }));
    await b.tab().poll();
    await (async () => {
      const t1 = b.tab();
      b.clock.jump(T0 + 2 * MIN);
      expect((await t1.poll()).sent).toBe(true);    // second refusal: 4 min
    })();
    const t2 = b.tab();
    b.clock.jump(T0 + 2 * MIN + 3 * MIN);
    expect(await t2.poll()).toMatchObject({ sent: false, reason: 'gate' });
    b.clock.jump(T0 + 2 * MIN + 4 * MIN);
    expect((await t2.poll()).sent).toBe(true);
    expect(readGate(t2.store, b.clock.now()).fails).toBe(3);
  });

  it('clock set back: a stamp more than 16 min ahead is ignored, one within 16 min holds', async () => {
    const b = browser();
    const a = b.tab();
    writeGate(a.store, { nextAt: T0 + 10 * MIN, fails: 0, lastStartAt: T0 - MIN });
    expect(await a.poll()).toMatchObject({ sent: false, reason: 'gate' });
    writeGate(a.store, { nextAt: T0 + 3 * 60 * MIN, fails: 0, lastStartAt: T0 + 3 * 60 * MIN - MIN });
    expect((await a.poll()).sent).toBe(true);
    expect(readGate(a.store, b.clock.now()).nextAt).toBe(T0 + MIN);
  });

  it('without Web Locks: a random 0 to 2 s jitter and a second read of the stamp before sending', async () => {
    const b = browser();
    const slow = b.tab({ noLocks: true, rng: () => 0.9 });
    const fast = b.tab({ noLocks: true, rng: () => 0.1 });
    const ps = [slow.poll(), fast.poll()];
    await b.clock.advance(2_000);
    const [rs, rf] = await Promise.all(ps);
    expect(rf.sent).toBe(true);
    expect(rs).toMatchObject({ sent: false, reason: 'gate' });
    expect(b.gateCalls().length).toBe(1);
    expect(b.gateCalls()[0].at).toBe(T0 + 200);
  });

  it('a storage that refuses the stamp sends nothing', async () => {
    const b = browser();
    const a = b.tab();
    b.hub.full.add(KEYS.oebbGate);
    expect(await a.poll()).toMatchObject({ sent: false, reason: 'store' });
    expect(b.f.calls.length).toBe(0);
  });
});
