// This browser's storage (website.md 4.6). memes4phil.github.io is shared by all of the owner's project sites,
// so every key of this site starts with "oeffiSpotti.". Reads and writes never throw: a broken or full storage
// is reported as a result, and a missing storage is replaced by one in memory.

export const PREFIX = 'oeffiSpotti.';
export const KEYS = {
  oebbLog: 'oeffiSpotti.oebb.log.v1',
  oebbGate: 'oeffiSpotti.oebb.gate.v1',
  oebbConfig: 'oeffiSpotti.oebb.config.v1',
  settings: 'oeffiSpotti.settings.v1',
  lastVisitAt: 'oeffiSpotti.lastVisitAt.v1',
} as const;

export type WriteResult = 'ok' | 'quota' | 'error';

/** True for the errors browsers throw when a write exceeds the storage quota. */
export function isQuotaError(e: unknown): boolean {
  if (!e || typeof e !== 'object') return false;
  const { name, code } = e as { name?: unknown; code?: unknown };
  return name === 'QuotaExceededError' || name === 'NS_ERROR_DOM_QUOTA_REACHED' || code === 22 || code === 1014;
}

/** A Storage held in memory: the fallback when the page may not use localStorage. */
export function memoryStorage(): Storage {
  const m = new Map<string, string>();
  const s = {
    get length() { return m.size; },
    key: (i: number) => [...m.keys()][i] ?? null,
    getItem: (k: string) => (m.has(k) ? m.get(k)! : null),
    setItem: (k: string, v: string) => { m.set(String(k), String(v)); },
    removeItem: (k: string) => { m.delete(k); },
    clear: () => { m.clear(); },
  };
  return s as Storage;
}

export class Store {
  constructor(readonly storage: Storage) {}

  get(key: string): string | null {
    try {
      return this.storage.getItem(key);
    } catch {
      return null;
    }
  }

  set(key: string, value: string): WriteResult {
    try {
      this.storage.setItem(key, value);
      return 'ok';
    } catch (e) {
      return isQuotaError(e) ? 'quota' : 'error';
    }
  }

  remove(key: string): void {
    try {
      this.storage.removeItem(key);
    } catch {
      /* nothing to do */
    }
  }

  getJson(key: string): unknown {
    const text = this.get(key);
    if (text == null) return null;
    try {
      return JSON.parse(text) as unknown;
    } catch {
      return null;
    }
  }

  setJson(key: string, value: unknown): WriteResult {
    return this.set(key, JSON.stringify(value));
  }

  /** Every key of this site; keys of the owner's other sites on the same origin are never listed. */
  ownKeys(): string[] {
    const out: string[] = [];
    try {
      for (let i = 0; i < this.storage.length; i++) {
        const k = this.storage.key(i);
        if (k != null && k.startsWith(PREFIX)) out.push(k);
      }
    } catch {
      /* nothing readable */
    }
    return out;
  }

  /** Removes every "oeffiSpotti." key (also the phase 0 key) and nothing else. */
  clearOwn(): string[] {
    const keys = this.ownKeys();
    for (const k of keys) this.remove(k);
    return keys;
  }
}

/**
 * The page's localStorage when it can be used, else a storage in memory. `persistent` is false for the one in
 * memory: it is gone on a reload and not shared with other tabs.
 */
export function openStorageInfo(candidate?: Storage | null): { storage: Storage; persistent: boolean } {
  if (candidate) return { storage: candidate, persistent: true };
  try {
    const ls = (globalThis as { localStorage?: Storage }).localStorage;
    if (ls) {
      ls.getItem(KEYS.settings);
      return { storage: ls, persistent: true };
    }
  } catch {
    /* blocked by the browser's settings */
  }
  return { storage: memoryStorage(), persistent: false };
}

/** The page's localStorage when it can be used, else a storage in memory. */
export function openStorage(candidate?: Storage | null): Storage {
  return openStorageInfo(candidate).storage;
}

/** UTF-8 length of a string without allocating it. */
export function utf8Bytes(s: string): number {
  let n = 0;
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i);
    if (c < 0x80) n += 1;
    else if (c < 0x800) n += 2;
    else if (c >= 0xd800 && c <= 0xdbff && i + 1 < s.length && (s.charCodeAt(i + 1) & 0xfc00) === 0xdc00) {
      n += 4;
      i++;
    } else n += 3;
  }
  return n;
}
