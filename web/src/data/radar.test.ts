import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { DEFAULT_SETTINGS, SNAPSHOT_URL, type DeliveryLog, type FeedEventJson, type RadarOptions } from '../contract';
import { Engine, readHim, readWl } from '../../../tools/golden/engine.mjs';
import { boardOutOf, eventOut, outputs } from '../../../tools/golden/model-json.mjs';
import { emptyLog, JOB_POLICY, LOCAL_POLICY, recordPoll, serializeLog } from '../../../tools/snapshot/log.mjs';
import { OEBB_CONFIG_URL, OEBB_GATE_URL } from './hafas';
import { createRadar, IDLE_AFTER_MS, newestFirst, recentOf, SourceFold, TICK_MS, type OebbSourceView } from './radar';
import { KEYS } from './storage';
import { fakeFetch, FakeLocks, FakePage, json, ManualClock, StorageHub, type FakeAnswer } from './testFakes';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const PHONE = path.join(ROOT, 'fixtures', 'raw', '20261212T2123-phone', 'wl');
const SYN = path.join(ROOT, 'fixtures', 'synthetic', 'him');
const PHONE_FILES = fs.readdirSync(PHONE).filter((f) => f.endsWith('.json')).sort();
const phone = (i: number) => fs.readFileSync(path.join(PHONE, PHONE_FILES[i]), 'utf8');
const syn = (name: string) => fs.readFileSync(path.join(SYN, name + '.json'), 'utf8');
const MIN = 60_000;
const T0 = Date.parse('2026-12-12T22:30:00+01:00');
const LAST = T0 - 2 * MIN; // the newest poll of the default window

const logCache = new Map<string, DeliveryLog>();

/** The phone answers `from` to `to - 1` as job polls 5 min apart, the last at `last`. */
function windowLog(from = 0, to = PHONE_FILES.length, last = LAST): DeliveryLog {
  const key = `${from}:${to}:${last}`;
  const hit = logCache.get(key);
  if (hit) return hit;
  const log = buildWindowLog(from, to, last);
  logCache.set(key, log);
  return log;
}
const textCache = new Map<DeliveryLog, string>();
/** The serialized window, the same string object every time (as a cached HTTP body would be). */
function windowText(from = 0, to = PHONE_FILES.length, last = LAST): string {
  const log = windowLog(from, to, last);
  let t = textCache.get(log);
  if (t === undefined) {
    t = serializeLog(log);
    textCache.set(log, t);
  }
  return t;
}

function buildWindowLog(from: number, to: number, last: number): DeliveryLog {
  let log = emptyLog('wl', 'wl.trafficInfoList');
  for (let i = from; i < to; i++) {
    const r = readWl(phone(i));
    if (r.outcome !== 'OK') throw new Error('phone body not OK');
    const at = last - (to - 1 - i) * 5 * MIN;
    log = recordPoll(log, { at, outcome: 'OK', why: '', items: r.items, capped: false, http: 200, bytes: null, ms: null, anomalies: [] }, JOB_POLICY).log;
  }
  return log;
}
const wlTimes = (from = 0, to = PHONE_FILES.length, last = LAST) => Array.from({ length: to - from }, (_, k) => last - (to - from - 1 - k) * 5 * MIN);

const HIM_CYCLE = ['base', 'adhoc', 'adhoc', 'planned', 'base', 'base'];

interface WorldOpts { window?: () => FakeAnswer; him?: (n: number) => FakeAnswer }

function world(o: WorldOpts = {}) {
  const clock = new ManualClock(T0);
  const hub = new StorageHub();
  const locks = new FakeLocks();
  let windowAnswer = o.window ?? (() => new Response(windowText(), { status: 200 }));
  let himN = 0;
  const himNames: string[] = [];
  const him = o.him ?? ((n: number) => json(syn(HIM_CYCLE[(n - 1) % HIM_CYCLE.length])));
  const f = fakeFetch((url) => {
    if (url === SNAPSHOT_URL) return windowAnswer();
    if (url === OEBB_CONFIG_URL) return new Response('x={hciVersion:"1.88",hciExt:"OEBB.14",hciAuth:{type:"AID",aid:"5vHavmuWPWIfetEe"}}', { status: 200 });
    if (url === OEBB_GATE_URL) {
      himN++;
      himNames.push(HIM_CYCLE[(himN - 1) % HIM_CYCLE.length]);
      return him(himN);
    }
    return new Error('unexpected request');
  }, clock.now);
  const tab = (over: Partial<RadarOptions> = {}) => {
    const t = hub.tab();
    const page = new FakePage(t);
    const radar = createRadar({
      snapshotUrl: SNAPSHOT_URL, oebb: 'live', fetch: f, now: clock.now, storage: t.storage, locks: locks.manager(),
      timers: clock.timers, page, rng: () => 0.5, ...over,
    });
    return { radar, page, storage: t.storage };
  };
  return {
    clock, hub, f, tab, himNames,
    setWindow(a: () => FakeAnswer) { windowAnswer = a; },
    gateCalls: () => f.calls.filter((c) => c.url === OEBB_GATE_URL),
    windowCalls: () => f.calls.filter((c) => c.url === SNAPSHOT_URL),
  };
}

/** The direct reducer: the WL answers at their times, the synthetic ÖBB answers at the times the radar asked. */
function direct(wlFrom: number, wlTo: number, himAt: number[], himNames: string[], last = LAST) {
  const wl = new Engine();
  wlTimes(wlFrom, wlTo, last).forEach((at, k) => wl.apply({ source: 'wl', at, ...(readWl(phone(wlFrom + k)) as never) }));
  const oebb = new Engine();
  himAt.forEach((at, k) => oebb.apply({ source: 'oebb', at, ...(readHim(syn(himNames[k]), 100) as never) }));
  return { wl, oebb };
}

describe('the fold', () => {
  it('a window of tracked Wiener Linien answers plus synthetic ÖBB answers gives the direct reducer\'s board and feed', async () => {
    const w = world();
    const { radar } = w.tab();
    radar.start();
    for (let i = 0; i < 5; i++) await w.clock.advance(MIN);
    const gate = w.gateCalls();
    expect(gate.map((c) => (c.at - T0) / MIN)).toEqual([0, 1, 2, 3, 4, 5]);
    const s = radar.state();
    const d = direct(0, PHONE_FILES.length, gate.map((c) => c.at), w.himNames);
    expect(s.board).toEqual(boardOutOf([...d.wl.incidents, ...d.oebb.incidents], s.now));
    const events = [...d.wl.events, ...d.oebb.events].map(eventOut).sort(newestFirst);
    expect(s.events).toEqual(events);
    expect(s.health.wl.freshness).toBe('FRESH');
    expect(s.health.oebb.freshness).toBe('FRESH');
    expect(s.allFresh).toBe(true);
    expect(Object.keys(s.stations).length).toBeGreaterThan(0);
    radar.stop();
  });

  it('incremental apply equals a full refold; a rebased window refolds', () => {
    const full = windowLog();
    const half2 = windowLog(0, 6, LAST - 5 * 5 * MIN);
    // the shorter window is the start of the longer one
    expect(full.polls.slice(0, 6)).toEqual(half2.polls);
    const a = new SourceFold();
    expect(a.update(half2)).toBe('refold');
    expect(a.update(full)).toBe('incremental');
    const b = new SourceFold();
    expect(b.update(full)).toBe('refold');
    expect(outputs(a.engine!, LAST)).toEqual(outputs(b.engine!, LAST));
    expect(a.update(full)).toBe('none');
    // a rebase: the window now starts at the 4th answer
    const rebased = windowLog(3, PHONE_FILES.length);
    expect(a.update(rebased)).toBe('refold');
    const c = new SourceFold();
    c.update(rebased);
    expect(outputs(a.engine!, LAST)).toEqual(outputs(c.engine!, LAST));
  });

  it('a log whose fold failed is not folded again; the next different log is', () => {
    const log = windowLog();
    const h = Object.keys(log.payloads)[0];
    const poisoned = { ...log, payloads: { ...log.payloads, [h]: { ...log.payloads[h], raw: { ...log.payloads[h].raw, relatedLinesDetails: 5 } } } };
    const f = new SourceFold();
    expect(f.update(poisoned)).toBe('error');
    const v = f.version;
    expect(f.update(poisoned)).toBe('none');      // an unchanged window reloaded every 150 s costs nothing
    expect([f.error, f.engine, f.version]).toEqual(['reduce_error', null, v]);
    expect(f.update(log)).toBe('refold');
    expect(f.error).toBeNull();
    expect(f.update(log)).toBe('none');
  });

  it('the radar applies a grown window incrementally and refolds a rebased one, with the same result as a fresh load', async () => {
    const w = world({ window: () => new Response(windowText(0, 6, LAST - 5 * 5 * MIN), { status: 200 }) });
    const { radar } = w.tab({ oebb: 'off' });
    radar.start();
    await w.clock.advance(0);
    expect(radar.state().health.wl.snapshot?.polls).toBe(6);
    w.setWindow(() => new Response(windowText(), { status: 200 }));
    await w.clock.advance(150_000);
    const grown = radar.state();
    expect(grown.health.wl.snapshot?.polls).toBe(PHONE_FILES.length);
    const fresh = w.tab({ oebb: 'off' }).radar;
    fresh.start();
    await w.clock.advance(0);
    expect(grown.events).toEqual(fresh.state().events);
    expect(grown.board).toEqual({ ...fresh.state().board, asOf: grown.board.asOf });
    w.setWindow(() => new Response(windowText(3), { status: 200 }));
    await w.clock.advance(150_000);
    const d = direct(3, PHONE_FILES.length, [], []);
    expect(radar.state().events).toEqual(d.wl.events.map(eventOut).sort(newestFirst));
    radar.stop();
    fresh.stop();
  });

  it('merges the feed newest first: at descending, Wiener Linien before ÖBB, then id descending', async () => {
    // the window's base poll and the first ÖBB poll at the same instant: two BASELINE events at T0
    const w = world({ window: () => new Response(windowText(0, PHONE_FILES.length, T0 + 50 * MIN), { status: 200 }) });
    const { radar } = w.tab();
    radar.start();
    await w.clock.advance(0);
    const ev = radar.state().events;
    const same = ev.filter((e) => Date.parse(e.at) === T0);
    expect(new Set(same.map((e) => e.source))).toEqual(new Set(['wl', 'oebb']));
    for (let i = 1; i < ev.length; i++) expect(newestFirst(ev[i - 1], ev[i])).toBeLessThan(0);
    const firstOebb = same.findIndex((e) => e.source === 'oebb');
    expect(same.slice(0, firstOebb).every((e) => e.source === 'wl')).toBe(true);
    expect(same.slice(firstOebb).every((e) => e.source === 'oebb')).toBe(true);
    radar.stop();
  });

  it('incident, incidentByKey and eventsOf cover both sources', async () => {
    const w = world();
    const { radar } = w.tab();
    radar.start();
    for (let i = 0; i < 4; i++) await w.clock.advance(MIN);
    const s = radar.state();
    const ids = [...new Set(s.events.map((e) => e.incidentId).filter((x): x is string => x != null))];
    expect(ids.some((id) => id.startsWith('oebb:'))).toBe(true);
    expect(ids.some((id) => !id.startsWith('oebb:'))).toBe(true);
    for (const id of ids) {
      const inc = s.incident(id);
      expect(inc?.id).toBe(id);
      const evs = s.eventsOf(id);
      expect(evs.length).toBeGreaterThan(0);
      expect(evs.every((e) => e.incidentId === id)).toBe(true);
      for (let i = 1; i < evs.length; i++) expect(Date.parse(evs[i].at) >= Date.parse(evs[i - 1].at)).toBe(true);
      const byKey = s.incidentByKey(inc!.key)!;
      expect(byKey.key).toBe(inc!.key);
      expect(Date.parse(byKey.times.firstSeen)).toBeGreaterThanOrEqual(Date.parse(inc!.times.firstSeen));
    }
    expect(s.incident('nope@20260101T000000Z')).toBeNull();
    expect(s.incidentByKey('nope')).toBeNull();
    expect(s.eventsOf('nope')).toEqual([]);
    radar.stop();
  });

  it('a reducer exception in Wiener Linien gives LOAD_FAILED reduce_error and leaves ÖBB', async () => {
    const log = windowLog();
    const h = Object.keys(log.payloads)[0];
    const poisoned = { ...log, payloads: { ...log.payloads, [h]: { ...log.payloads[h], raw: { ...log.payloads[h].raw, relatedLinesDetails: 5 } } } };
    const w = world({ window: () => new Response(serializeLog(poisoned), { status: 200 }) });
    const { radar } = w.tab();
    radar.start();
    await w.clock.advance(0);
    const s = radar.state();
    expect(s.health.wl.freshness).toBe('LOAD_FAILED');
    expect(s.health.wl.why).toBe('reduce_error');
    expect(s.health.oebb.freshness).toBe('FRESH');
    expect(s.events.length).toBeGreaterThan(0);
    expect(s.events.every((e) => e.source === 'oebb')).toBe(true);
    expect(s.notice.kind === 'ALL_CLEAR').toBe(false);
    radar.stop();
  });

  it('a reducer exception in ÖBB gives LOAD_FAILED reduce_error and leaves Wiener Linien', async () => {
    const r = readHim(syn('base'), 100);
    if (r.outcome !== 'OK') throw new Error('synthetic answer not OK');
    const bad = r.items.map((it, k) => (k === 0 ? { ...it, raw: { ...it.raw, edges: 5 } } : it));
    const log = recordPoll(emptyLog('oebb', 'oebb.HimSearch'), { at: T0 - 5 * MIN, outcome: 'OK', why: '', items: bad, capped: false, http: 200, bytes: null, ms: null, anomalies: [] }, LOCAL_POLICY).log;
    const w = world();
    const t = w.tab({ oebb: 'off' }); // only to reach the storage before a live tab starts
    t.storage.setItem(KEYS.oebbLog, serializeLog(log));
    const { radar } = w.tab();
    radar.start();
    await w.clock.advance(0);
    const s = radar.state();
    expect(s.health.oebb.freshness).toBe('LOAD_FAILED');
    expect(s.health.oebb.why).toBe('reduce_error');
    expect(s.health.wl.freshness).toBe('FRESH');
    expect(s.events.every((e) => e.source === 'wl')).toBe(true);
    radar.stop();
  });
});

describe('freshness through the radar', () => {
  it('before any data both sources are NO_DATA_YET; Wiener Linien says it is loading', () => {
    const w = world();
    const { radar } = w.tab();
    const s = radar.state();
    expect(s.health.wl.freshness).toBe('NO_DATA_YET');
    expect(s.health.wl.snapshot).toMatchObject({ url: SNAPSHOT_URL, loadedAt: null, loadError: null });
    expect(s.health.oebb.freshness).toBe('NO_DATA_YET');
    expect(s.notice).toEqual({ kind: 'NO_CURRENT_DATA', sources: ['wl', 'oebb'] });
    expect(s.allFresh).toBe(false);
    expect(s.lastVisitAt).toBeNull();
  });

  it('the window ages into DELAYED after 25 min and STALE after 60 min while the file does not change', async () => {
    const w = world();
    const { radar } = w.tab({ oebb: 'off' });
    radar.start();
    await w.clock.advance(0);
    expect(radar.state().health.wl.freshness).toBe('FRESH');
    await w.clock.advance(25 * MIN - 2 * MIN);
    expect(radar.state().health.wl.freshness).toBe('FRESH');
    await w.clock.advance(1);
    expect(radar.state().health.wl.freshness).toBe('DELAYED');
    await w.clock.advance(35 * MIN);
    expect(radar.state().health.wl.freshness).toBe('STALE');
    radar.stop();
  });

  it('a missing data branch is LOAD_FAILED http_404 and the reload interval doubles', async () => {
    const w = world({ window: () => new Response('404: Not Found', { status: 404 }) });
    const { radar } = w.tab({ oebb: 'off' });
    radar.start();
    await w.clock.advance(30 * MIN);
    const s = radar.state();
    expect(s.health.wl.freshness).toBe('LOAD_FAILED');
    expect(s.health.wl.why).toBe('http_404');
    const at = w.windowCalls().map((c) => (c.at - T0) / 1000);
    expect(at).toEqual([0, 300, 900, 1800]);
    radar.stop();
  });

  it('ÖBB switched off is OFF, sends nothing, and never lets the board say all clear', async () => {
    const w = world();
    const { radar } = w.tab();
    radar.setSettings({ oebbLive: false });
    radar.start();
    await w.clock.advance(10 * MIN);
    expect(w.gateCalls().length).toBe(0);
    const s = radar.state();
    expect(s.health.oebb.freshness).toBe('OFF');
    expect(s.allFresh).toBe(false);
    expect(s.notice.kind).not.toBe('ALL_CLEAR');
    radar.setSettings({ oebbLive: true });
    await w.clock.advance(0);
    expect(w.gateCalls().length).toBe(1);
    radar.stop();
  });

  it('oebb "off" and "synthetic" without a fetch never ask ÖBB', async () => {
    const w = world();
    const { radar } = w.tab({ oebb: 'off' });
    radar.start();
    await w.clock.advance(5 * MIN);
    expect(w.gateCalls().length).toBe(0);
    expect(radar.state().health.oebb.freshness).toBe('OFF');
    radar.stop();
    const syn = createRadar({ oebb: 'synthetic', storage: new StorageHub().tab().storage, now: () => T0 });
    expect(syn.state().health.oebb.freshness).toBe('OFF');
  });
});

describe('when ÖBB is asked (website.md 4.3)', () => {
  it('hidden sends nothing; becoming visible asks at once and reloads the window', async () => {
    const w = world();
    const { radar, page } = w.tab();
    page.isVisible = false;
    radar.start();
    await w.clock.advance(10 * MIN);
    expect(w.gateCalls().length).toBe(0);
    expect(w.windowCalls().length).toBe(1); // the first load only
    page.setVisible(true);
    await w.clock.advance(0);
    expect(w.gateCalls().length).toBe(1);
    expect(w.windowCalls().length).toBe(2);
    page.setVisible(false);
    await w.clock.advance(10 * MIN);
    expect(w.gateCalls().length).toBe(1);
    expect(w.windowCalls().length).toBe(2);
    radar.stop();
  });

  it('every 60 s while active, every 120 s after 15 min without input, back to 60 s on input', async () => {
    const w = world();
    const { radar } = w.tab();
    radar.start();
    await w.clock.advance(IDLE_AFTER_MS + 10 * MIN);
    const at = w.gateCalls().map((c) => (c.at - T0) / MIN);
    expect(at.slice(0, 16)).toEqual([0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15]);
    const idle = at.slice(16);
    for (let i = 1; i < idle.length; i++) expect(idle[i] - idle[i - 1]).toBe(2);
    expect(idle.length).toBe(5);
    radar.noteActivity();
    const n = w.gateCalls().length;
    await w.clock.advance(3 * MIN);
    expect(w.gateCalls().length - n).toBeGreaterThanOrEqual(2);
    radar.stop();
  });

  it('never while offline; back online it asks again', async () => {
    const w = world();
    const { radar, page } = w.tab();
    page.isOnline = false;
    radar.start();
    await w.clock.advance(5 * MIN);
    expect(w.gateCalls().length).toBe(0);
    page.setOnline(true);
    await w.clock.advance(0);
    expect(w.gateCalls().length).toBe(1);
    radar.stop();
  });

  it('"Aktualisieren" never goes past the gates: it reports the waits', async () => {
    const w = world();
    const { radar } = w.tab();
    radar.start();
    await w.clock.advance(10_000);
    const r = await radar.refresh();
    expect(r.waits).toEqual([{ source: 'wl', until: T0 + MIN }, { source: 'oebb', until: T0 + MIN }]);
    expect(w.gateCalls().length).toBe(1);
    expect(w.windowCalls().length).toBe(1);
    // the moment both gates open (before the radar's own timers fire), a refresh asks both
    w.clock.jump(T0 + MIN);
    const r2 = await radar.refresh();
    expect(r2.waits).toEqual([]);
    expect(w.windowCalls().length).toBe(2);
    expect(w.gateCalls().length).toBe(2);
    // and the radar's own timer then waits for the next minute instead of asking again
    await w.clock.advance(59_999);
    expect(w.gateCalls().length).toBe(2);
    await w.clock.advance(1);
    expect(w.gateCalls().length).toBe(3);
    radar.stop();
  });

  it('two tabs: one request per minute between them; the other tab applies the polls from the storage event', async () => {
    const w = world();
    const a = w.tab();
    const b = w.tab();
    a.radar.start();
    b.radar.start();
    await w.clock.advance(10 * MIN);
    const at = w.gateCalls().map((c) => c.at);
    expect(at.length).toBe(11);
    for (let i = 1; i < at.length; i++) expect(at[i] - at[i - 1]).toBeGreaterThanOrEqual(MIN);
    const ea = a.radar.state().events.filter((e) => e.source === 'oebb');
    const eb = b.radar.state().events.filter((e) => e.source === 'oebb');
    expect(ea.length).toBeGreaterThan(0);
    expect(eb).toEqual(ea);
    a.radar.stop();
    b.radar.stop();
  });

  it('a reload within 60 s sends nothing but shows the stored ÖBB log at once', async () => {
    const w = world();
    const first = w.tab();
    first.radar.start();
    await w.clock.advance(30_000);
    first.radar.stop();
    w.hub.close(first.storage);
    const before = first.radar.state().events.filter((e) => e.source === 'oebb');
    const again = w.tab();
    again.radar.start();
    expect(again.radar.state().events.filter((e) => e.source === 'oebb')).toEqual(before);
    await w.clock.advance(29_000);
    expect(w.gateCalls().length).toBe(1);
    await w.clock.advance(1_000);
    expect(w.gateCalls().length).toBe(2);
    again.radar.stop();
  });

  it('without a storage that outlives the page (site data blocked) ÖBB stays off: reloads and tabs could not keep the minute', async () => {
    const saved = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
    Object.defineProperty(globalThis, 'localStorage', { configurable: true, get() { throw new DOMException('denied', 'SecurityError'); } });
    try {
      const w = world();
      // three reloads 10 s apart, and a second tab
      for (let i = 0; i < 3; i++) {
        const { radar } = w.tab({ storage: undefined });
        radar.start();
        await w.clock.advance(10_000);
        const s = radar.state();
        expect([s.health.oebb.freshness, s.health.oebb.why]).toEqual(['OFF', 'no_storage']);
        expect(s.notice.kind).not.toBe('ALL_CLEAR');
        expect(s.health.wl.freshness).toBe('FRESH');   // Wiener Linien is not affected
        radar.stop();
      }
      const a = w.tab({ storage: undefined }).radar;
      const b = w.tab({ storage: undefined }).radar;
      a.start();
      b.start();
      await w.clock.advance(3 * MIN);
      expect(w.gateCalls().length).toBe(0);
      expect(w.f.calls.filter((c) => c.url === OEBB_CONFIG_URL).length).toBe(0);
      a.stop();
      b.stop();
    } finally {
      if (saved) Object.defineProperty(globalThis, 'localStorage', saved);
      else delete (globalThis as { localStorage?: unknown }).localStorage;
    }
  });

  it('a gate stamp that cannot be written sends nothing and retries once a minute, not in a loop', async () => {
    const w = world();
    const inner = w.hub.tab().storage;
    w.hub.full.add(KEYS.oebbGate);
    const tries: number[] = [];
    const storage = {
      get length() { return inner.length; },
      key: (i: number) => inner.key(i),
      getItem: (k: string) => inner.getItem(k),
      setItem: (k: string, v: string) => {
        if (k === KEYS.oebbGate) tries.push(w.clock.now());
        inner.setItem(k, v);
      },
      removeItem: (k: string) => inner.removeItem(k),
      clear: () => inner.clear(),
    } as Storage;
    // a zero-delay loop would never let the clock move on: stop it with an error instead of hanging the test
    let zeroDelays = 0;
    const timers = {
      set: (fn: () => void, ms: number) => {
        if (ms <= 0 && ++zeroDelays > 50) throw new Error('zero-delay loop');
        return w.clock.timers.set(fn, ms);
      },
      clear: (id: number) => w.clock.timers.clear(id),
    };
    const emits: number[] = [];
    const { radar } = w.tab({ storage, timers });
    radar.subscribe(() => emits.push(w.clock.now()));
    radar.start();
    await w.clock.advance(3 * MIN);
    expect(w.gateCalls().length).toBe(0);
    expect(tries.map((t) => (t - T0) / MIN)).toEqual([0, 1, 2, 3]);
    expect(zeroDelays).toBeLessThan(10);
    expect(emits.filter((t) => t === T0).length).toBeLessThan(10);
    expect(radar.state().notice.kind).not.toBe('ALL_CLEAR');
    radar.stop();
  });

  it('three blocked refusals make BLOCKED with its token', async () => {
    const w = world({ him: () => new TypeError('Failed to fetch') });
    const { radar } = w.tab();
    radar.start();
    await w.clock.advance(20 * MIN);
    const s = radar.state();
    expect(s.health.oebb.freshness).toBe('BLOCKED');
    expect(s.health.oebb.why).toBe('blocked_wl_ok');
    radar.stop();
  });
});

describe('this browser\'s data', () => {
  it('settings round trip and follow another tab', async () => {
    const w = world();
    const a = w.tab({ oebb: 'off' });
    const b = w.tab({ oebb: 'off' });
    a.radar.start();
    b.radar.start();
    expect(a.radar.settings()).toEqual(DEFAULT_SETTINGS);
    let n = 0;
    b.radar.subscribe(() => { n++; });
    a.radar.setSettings({ lang: 'en', feedFilter: 'PLANNED' });
    expect(JSON.parse(a.storage.getItem(KEYS.settings)!)).toEqual({ ...DEFAULT_SETTINGS, lang: 'en', feedFilter: 'PLANNED' });
    await w.clock.advance(0);
    expect(b.radar.settings()).toEqual({ ...DEFAULT_SETTINGS, lang: 'en', feedFilter: 'PLANNED' });
    expect(n).toBeGreaterThan(0);
    a.radar.stop();
    b.radar.stop();
  });

  it('clearLocalData removes only "oeffiSpotti." keys, resets ÖBB, and keeps the gate shut', async () => {
    const w = world();
    const { radar, storage } = w.tab();
    storage.setItem('otherProject.key', 'keep');
    storage.setItem('oeffiSpotti.phase0.lastRunAt', '1');
    radar.start();
    radar.setSettings({ artStyle: 'lines' });
    await w.clock.advance(10_000);
    expect(radar.state().events.some((e) => e.source === 'oebb')).toBe(true);
    radar.clearLocalData();
    const keys = [...w.hub.data.keys()].sort();
    expect(keys).toEqual([KEYS.oebbGate, 'otherProject.key']);
    expect(radar.settings()).toEqual(DEFAULT_SETTINGS);
    const s = radar.state();
    expect(s.events.some((e) => e.source === 'oebb')).toBe(false);
    expect(s.health.oebb.freshness).toBe('NO_DATA_YET');
    expect(s.lastVisitAt).toBeNull();
    // no early request because of the clear
    await w.clock.advance(49_000);
    expect(w.gateCalls().length).toBe(1);
    await w.clock.advance(1_000);
    expect(w.gateCalls().length).toBe(2);
    radar.stop();
  });

  it('lastVisitAt is stored when the page hides after at least 10 s visible, and read on the next load', async () => {
    const w = world();
    const a = w.tab({ oebb: 'off' });
    a.radar.start();
    await w.clock.advance(5_000);
    a.page.setVisible(false);
    expect(a.storage.getItem(KEYS.lastVisitAt)).toBeNull();
    a.page.setVisible(true);
    await w.clock.advance(10_000);
    a.page.setVisible(false);
    expect(Number(a.storage.getItem(KEYS.lastVisitAt))).toBe(T0 + 15_000);
    expect(a.radar.state().lastVisitAt).toBeNull(); // the value from before this page load
    a.radar.stop();
    const b = w.tab({ oebb: 'off' });
    expect(b.radar.state().lastVisitAt).toBe(T0 + 15_000);
  });

  it('the ÖBB view tells where the log is kept and how big it is', async () => {
    const w = world();
    const { radar } = w.tab();
    radar.start();
    await w.clock.advance(0);
    const o = radar.state().health.oebb as OebbSourceView;
    expect(o.storage).toEqual({ mode: 'local', dropped: null });
    expect(o.storedBytes).toBe(new TextEncoder().encode(w.hub.data.get(KEYS.oebbLog)!).length);
    expect(o.configFrom).toBe('live');
    expect(o.configReadAt).toBe(T0);
    expect(o.nextAt).toBe(T0 + MIN);
    expect(o.recent[0]).toMatchObject({ outcome: 'OK', reason: 'base' });
    radar.stop();
  });
});

describe('emitting', () => {
  it('re-emits every 15 s while visible, never while hidden; version grows only with data', async () => {
    const w = world();
    const { radar, page } = w.tab({ oebb: 'off' });
    let n = 0;
    radar.subscribe(() => { n++; });
    radar.start();
    await w.clock.advance(0);
    const v = radar.state().version;
    n = 0;
    await w.clock.advance(4 * TICK_MS);
    expect(n).toBe(4);
    expect(radar.state().version).toBe(v);
    page.setVisible(false);
    n = 0;
    await w.clock.advance(10 * TICK_MS);
    expect(n).toBe(0);
    radar.stop();
  });

  it('a state is the same object at the same instant and recomputed on the next millisecond', async () => {
    const w = world();
    const { radar } = w.tab({ oebb: 'off' });
    radar.start();
    await w.clock.advance(0);
    const s1 = radar.state();
    expect(radar.state()).toBe(s1);
    w.clock.jump(w.clock.now() + 1);
    const s2 = radar.state();
    expect(s2).not.toBe(s1);
    expect(s2.now).toBe(s1.now + 1);
    expect(s2.events).toBe(s1.events); // the projection is kept while the data stays
    radar.stop();
  });
});

describe('recentOf', () => {
  it('counts appeared, changed and gone per recorded poll, newest first, at most 20', () => {
    const log = windowLog();
    const r = recentOf(log);
    expect(r.length).toBe(log.polls.length);
    expect(r[r.length - 1]).toMatchObject({ reason: 'base', appeared: log.polls[0].set.length, changed: 0, gone: 0 });
    expect(r.map((x) => x.at)).toEqual(log.polls.map((p) => Date.parse(p.at)).reverse());
    for (const [k, p] of log.polls.entries()) {
      const v = r[r.length - 1 - k];
      expect(v.appeared + v.changed).toBe(p.set.length);
      expect(v.gone).toBe(p.gone.length);
    }
    expect(recentOf(null)).toEqual([]);
  });
});

// keeps the type import used even when a test above changes
export type _E = FeedEventJson;
