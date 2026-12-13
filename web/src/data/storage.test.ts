import { describe, expect, it } from 'vitest';
import { isQuotaError, KEYS, memoryStorage, openStorage, openStorageInfo, PREFIX, Store, utf8Bytes } from './storage';
import { StorageHub } from './testFakes';

describe('keys', () => {
  it('all start with the site prefix', () => {
    expect(PREFIX).toBe('oeffiSpotti.');
    for (const k of Object.values(KEYS)) expect(k.startsWith(PREFIX)).toBe(true);
    expect(KEYS).toEqual({
      oebbLog: 'oeffiSpotti.oebb.log.v1',
      oebbGate: 'oeffiSpotti.oebb.gate.v1',
      oebbConfig: 'oeffiSpotti.oebb.config.v1',
      settings: 'oeffiSpotti.settings.v1',
      lastVisitAt: 'oeffiSpotti.lastVisitAt.v1',
    });
  });
});

describe('Store', () => {
  it('reads, writes and removes; JSON helpers tolerate rubbish', () => {
    const s = new Store(memoryStorage());
    expect(s.get('a')).toBeNull();
    expect(s.set('a', '1')).toBe('ok');
    expect(s.get('a')).toBe('1');
    expect(s.setJson('b', { x: 1 })).toBe('ok');
    expect(s.getJson('b')).toEqual({ x: 1 });
    s.set('c', '{not json');
    expect(s.getJson('c')).toBeNull();
    s.remove('a');
    expect(s.get('a')).toBeNull();
  });

  it('reports a full storage as "quota" and never throws', () => {
    const hub = new StorageHub();
    hub.quota = 10;
    const s = new Store(hub.tab().storage);
    expect(s.set('k', 'short')).toBe('ok');
    expect(s.set('k2', 'far too long for the quota')).toBe('quota');
    expect(s.get('k2')).toBeNull();
  });

  it('reports other write failures as "error" and reads of a broken storage as null', () => {
    const broken = {
      length: 0,
      key: () => { throw new Error('x'); },
      getItem: () => { throw new Error('x'); },
      setItem: () => { throw new Error('x'); },
      removeItem: () => { throw new Error('x'); },
      clear: () => {},
    } as unknown as Storage;
    const s = new Store(broken);
    expect(s.get('a')).toBeNull();
    expect(s.set('a', '1')).toBe('error');
    expect(() => s.remove('a')).not.toThrow();
    expect(s.ownKeys()).toEqual([]);
  });

  it('clearOwn removes every "oeffiSpotti." key, also the phase 0 key, and nothing of the other sites on the origin', () => {
    const st = memoryStorage();
    st.setItem('oeffiSpotti.oebb.log.v1', 'x');
    st.setItem('oeffiSpotti.settings.v1', 'x');
    st.setItem('oeffiSpotti.phase0.lastRunAt', '1');
    st.setItem('otherSite.settings', 'keep');
    st.setItem('oeffiSpottiNot', 'keep');
    st.setItem('theme', 'keep');
    const s = new Store(st);
    expect(s.clearOwn().sort()).toEqual(['oeffiSpotti.oebb.log.v1', 'oeffiSpotti.phase0.lastRunAt', 'oeffiSpotti.settings.v1']);
    expect([...Array(st.length).keys()].map((i) => st.key(i)).sort()).toEqual(['oeffiSpottiNot', 'otherSite.settings', 'theme']);
  });
});

describe('helpers', () => {
  it('isQuotaError knows the browsers\' names and codes', () => {
    expect(isQuotaError(new DOMException('x', 'QuotaExceededError'))).toBe(true);
    expect(isQuotaError({ name: 'NS_ERROR_DOM_QUOTA_REACHED' })).toBe(true);
    expect(isQuotaError({ code: 22 })).toBe(true);
    expect(isQuotaError(new Error('x'))).toBe(false);
    expect(isQuotaError(null)).toBe(false);
  });

  it('openStorage uses the given storage, else memory when there is no localStorage', () => {
    const m = memoryStorage();
    expect(openStorage(m)).toBe(m);
    const fallback = openStorage(null);
    fallback.setItem('a', 'b');
    expect(fallback.getItem('a')).toBe('b');
    // the one in memory is reported, so the ÖBB gate is not trusted across reloads and tabs
    expect(openStorageInfo(m).persistent).toBe(true);
    expect(openStorageInfo(null).persistent).toBe(false);
  });

  it('utf8Bytes counts like TextEncoder', () => {
    for (const s of ['', 'abc', 'Störung – Wien', '😀 x', '\ud800 lone']) {
      expect(utf8Bytes(s)).toBe(new TextEncoder().encode(s).length);
    }
  });
});
