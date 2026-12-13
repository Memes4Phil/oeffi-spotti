import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import type { Delivery } from '../contract';
import { readHim } from '../../../tools/golden/engine.mjs';
import { emptyLog, LOCAL_POLICY, LOCAL_ROLL, parseLog, recordPoll, rollWindow, serializeLog } from '../../../tools/snapshot/log.mjs';
import { blockedStreak, LocalLog } from './localLog';
import { KEYS, Store } from './storage';
import { ManualClock, StorageHub } from './testFakes';

const SYN = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'fixtures', 'synthetic', 'him');
const body = (name: string) => fs.readFileSync(path.join(SYN, name + '.json'), 'utf8');
const T0 = Date.parse('2026-12-12T22:00:00+01:00');
const DAY = 86_400_000;

function ok(at: number, name = 'base'): Delivery {
  const r = readHim(body(name), 100);
  if (r.outcome !== 'OK') throw new Error('synthetic answer not OK');
  return { at, outcome: 'OK', why: '', items: r.items, capped: !!r.capped, http: 200, bytes: 1, ms: 100, anomalies: [] };
}
const refused = (at: number, why: string): Delivery => ({ at, outcome: 'REFUSED', why, items: null, capped: false, http: null, bytes: null, ms: 5, anomalies: [] });

describe('LocalLog', () => {
  it('records every delivery under LOCAL_POLICY and saves the log as window.json does', () => {
    const hub = new StorageHub();
    const clock = new ManualClock(T0);
    const l = new LocalLog(new Store(hub.tab().storage), clock.now);
    l.sync();
    expect(l.record(ok(T0)).reason).toBe('base');
    expect(l.record(ok(T0 + 60_000)).reason).toBe('all');          // unchanged, still recorded
    expect(l.record(refused(T0 + 120_000, 'err_AUTH')).reason).toBe('failure');
    const stored = hub.data.get(KEYS.oebbLog)!;
    expect(stored).toBe(serializeLog(l.log));
    const p = parseLog(stored);
    expect(p.ok && p.log.source === 'oebb' && p.log.feed === 'oebb.HimSearch' && p.log.polls.length === 3).toBe(true);
    expect(l.bytes).toBe(new TextEncoder().encode(stored).length);
    expect(l.mode).toBe('local');
  });

  it('adopts what another tab wrote before recording, so both tabs extend one log', () => {
    const hub = new StorageHub();
    const clock = new ManualClock(T0);
    const a = new LocalLog(new Store(hub.tab().storage), clock.now);
    const b = new LocalLog(new Store(hub.tab().storage), clock.now);
    a.record(ok(T0));
    b.record(ok(T0 + 60_000, 'adhoc'));
    a.record(ok(T0 + 120_000, 'adhoc'));
    expect(a.log.polls.map((p) => p.reason)).toEqual(['base', 'change', 'all']);
    expect(b.sync()).toBe(true);
    expect(b.log.polls.length).toBe(3);
    expect(b.sync()).toBe(false);
  });

  it('on a full storage rolls to one day; if that still fails keeps the log in memory only', () => {
    const hub = new StorageHub();
    const clock = new ManualClock(T0);
    const l = new LocalLog(new Store(hub.tab().storage), clock.now);
    // three days of polls, one per day
    l.record(ok(T0));
    l.record(ok(T0 + DAY, 'adhoc'));
    clock.jump(T0 + 2 * DAY);
    const third = ok(T0 + 2 * DAY, 'planned');
    const full = rollWindow(recordPoll(l.log, third, LOCAL_POLICY).log, clock.now(), LOCAL_ROLL).log;
    const oneDay = rollWindow(full, clock.now(), { ...LOCAL_ROLL, keepMs: DAY }).log;
    // the 7-day log does not fit, the one-day log does
    hub.quota = KEYS.oebbLog.length + serializeLog(oneDay).length;
    expect(serializeLog(full).length).toBeGreaterThan(serializeLog(oneDay).length);
    l.record(third);
    expect(l.mode).toBe('local');
    expect(l.log).toEqual(oneDay);
    // rolled to the latest 03:00 at least one day back: the oldest poll is gone
    expect(Date.parse(l.log.polls[0].at)).toBeGreaterThan(T0);
    expect(hub.data.get(KEYS.oebbLog)).toBe(serializeLog(l.log));

    hub.full.add(KEYS.oebbLog);
    l.record(ok(T0 + 2 * DAY + 60_000, 'planned'));
    expect(l.mode).toBe('memory');
    const memPolls = l.log.polls.length;
    // the stale stored copy is not adopted over the memory log
    expect(l.sync()).toBe(false);
    l.record(ok(T0 + 2 * DAY + 120_000, 'base'));
    expect(l.log.polls.length).toBe(memPolls + 1);
    // once the storage takes it again, the log is stored again
    hub.full.clear();
    hub.quota = Infinity;
    l.record(ok(T0 + 2 * DAY + 180_000, 'base'));
    expect(l.mode).toBe('local');
    expect(hub.data.get(KEYS.oebbLog)).toBe(serializeLog(l.log));
  });

  it('drops a stored log that fails validation, with a notice, and removes it', () => {
    const hub = new StorageHub();
    const tab = hub.tab();
    tab.storage.setItem(KEYS.oebbLog, '{"schema":1,"source":"oebb"}');
    const l = new LocalLog(new Store(tab.storage), () => T0);
    expect(l.sync()).toBe(true);
    expect(l.dropped).toMatch(/^shape:/);
    expect(l.log.polls).toEqual([]);
    expect(hub.data.has(KEYS.oebbLog)).toBe(false);
    // a Wiener Linien log under the ÖBB key is dropped too
    tab.storage.setItem(KEYS.oebbLog, serializeLog(emptyLog('wl', 'wl.trafficInfoList')));
    const m = new LocalLog(new Store(tab.storage), () => T0);
    m.sync();
    expect(m.dropped).toBe('shape:source');
    tab.storage.setItem(KEYS.oebbLog, 'not json');
    const n = new LocalLog(new Store(tab.storage), () => T0);
    n.sync();
    expect(n.dropped).toBe('non_json');
  });

  it('clock set back: a few minutes are bridged, more than 16 min drops the log', () => {
    const hub = new StorageHub();
    const l = new LocalLog(new Store(hub.tab().storage), () => T0);
    l.record(ok(T0));
    l.record(ok(T0 - 5 * 60_000, 'adhoc'));
    expect(l.log.polls.length).toBe(2);
    expect(Date.parse(l.log.polls[1].at)).toBe(T0 + 1);
    l.record(ok(T0 - 60 * 60_000, 'adhoc'));
    expect(l.dropped).toBe('clock');
    expect(l.log.polls.length).toBe(1);
    expect(l.log.polls[0].reason).toBe('base');
  });

  it('a log removed by another tab is forgotten', () => {
    const hub = new StorageHub();
    const tab = hub.tab();
    const l = new LocalLog(new Store(tab.storage), () => T0);
    l.record(ok(T0));
    hub.data.delete(KEYS.oebbLog);
    expect(l.sync()).toBe(true);
    expect(l.log.polls).toEqual([]);
  });

  it('blockedStreak counts the newest blocked refusals in a row', () => {
    const hub = new StorageHub();
    const l = new LocalLog(new Store(hub.tab().storage), () => T0);
    l.record(refused(T0, 'blocked_wl_ok'));
    l.record(ok(T0 + 60_000));
    l.record(refused(T0 + 120_000, 'blocked_wl_ok'));
    l.record(refused(T0 + 180_000, 'blocked_wl_ok'));
    expect(blockedStreak(l.log)).toBe(2);
    l.record(refused(T0 + 240_000, 'blocked_wl_ok'));
    expect(blockedStreak(l.log)).toBe(3);
    l.record(refused(T0 + 300_000, 'http_500'));
    expect(blockedStreak(l.log)).toBe(0);
  });
});
