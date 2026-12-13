// The site's settings (website.md 5.7), stored in this browser only under oeffiSpotti.settings.v1.
import { DEFAULT_SETTINGS, type Settings } from '../contract';
import { KEYS, type Store, type WriteResult } from './storage';

const LANGS = ['auto', 'de', 'en'] as const;
const ART = ['random', 'blocks', 'lines'] as const;
const FILTERS = ['ALL', 'DISRUPTIONS', 'PLANNED', 'FACILITIES'] as const;

const oneOf = <T extends string>(list: readonly T[], v: unknown): v is T => typeof v === 'string' && (list as readonly string[]).includes(v);

/** Every known field that holds a valid value replaces the default; anything else is ignored. */
export function normalizeSettings(raw: unknown, base: Readonly<Settings> = DEFAULT_SETTINGS): Settings {
  const out: Settings = { ...base };
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return out;
  const r = raw as Record<string, unknown>;
  if (oneOf(LANGS, r.lang)) out.lang = r.lang;
  if (oneOf(ART, r.artStyle)) out.artStyle = r.artStyle;
  if (typeof r.oebbLive === 'boolean') out.oebbLive = r.oebbLive;
  if (oneOf(FILTERS, r.feedFilter)) out.feedFilter = r.feedFilter;
  return out;
}

export function loadSettings(store: Store): Settings {
  return normalizeSettings(store.getJson(KEYS.settings));
}

export function saveSettings(store: Store, s: Settings): WriteResult {
  return store.setJson(KEYS.settings, { lang: s.lang, artStyle: s.artStyle, oebbLive: s.oebbLive, feedFilter: s.feedFilter });
}

/** The settings after a patch; invalid values in the patch are ignored. */
export function patchSettings(current: Readonly<Settings>, patch: Partial<Settings>): Settings {
  return normalizeSettings(patch, current);
}

export function sameSettings(a: Readonly<Settings>, b: Readonly<Settings>): boolean {
  return a.lang === b.lang && a.artStyle === b.artStyle && a.oebbLive === b.oebbLive && a.feedFilter === b.feedFilter;
}
