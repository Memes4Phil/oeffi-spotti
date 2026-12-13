import { describe, expect, it } from 'vitest';
import { DEFAULT_SETTINGS, type Settings } from '../contract';
import { loadSettings, normalizeSettings, patchSettings, sameSettings, saveSettings } from './settings';
import { KEYS, memoryStorage, Store } from './storage';

describe('settings', () => {
  it('default to the contract defaults when nothing is stored', () => {
    expect(loadSettings(new Store(memoryStorage()))).toEqual(DEFAULT_SETTINGS);
  });

  it('round trip through the storage', () => {
    const store = new Store(memoryStorage());
    const s: Settings = { lang: 'en', artStyle: 'lines', oebbLive: false, feedFilter: 'FACILITIES' };
    expect(saveSettings(store, s)).toBe('ok');
    expect(JSON.parse(store.get(KEYS.settings)!)).toEqual(s);
    expect(loadSettings(store)).toEqual(s);
  });

  it('ignore invalid and unknown values field by field', () => {
    expect(normalizeSettings({ lang: 'fr', artStyle: 'blocks', oebbLive: 'yes', feedFilter: 'PLANNED', extra: 1 }))
      .toEqual({ ...DEFAULT_SETTINGS, artStyle: 'blocks', feedFilter: 'PLANNED' });
    expect(normalizeSettings(null)).toEqual(DEFAULT_SETTINGS);
    expect(normalizeSettings([1, 2])).toEqual(DEFAULT_SETTINGS);
    const store = new Store(memoryStorage());
    store.set(KEYS.settings, '{broken');
    expect(loadSettings(store)).toEqual(DEFAULT_SETTINGS);
  });

  it('patch only the given valid fields', () => {
    const cur: Settings = { lang: 'de', artStyle: 'random', oebbLive: true, feedFilter: 'ALL' };
    expect(patchSettings(cur, { oebbLive: false })).toEqual({ ...cur, oebbLive: false });
    expect(patchSettings(cur, { lang: 'xx' as never })).toEqual(cur);
    expect(sameSettings(cur, { ...cur })).toBe(true);
    expect(sameSettings(cur, { ...cur, feedFilter: 'PLANNED' })).toBe(false);
  });
});
