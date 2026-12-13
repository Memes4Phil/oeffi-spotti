// Fakes for the data layer's own tests (never imported by the site): a manual clock with timers, a storage shared
// by several fake tabs with storage events and a quota, a shared Web Locks manager, page signals, and a fetch that
// records every call. No network, no real timers except a zero delay to let promises settle.
import type { PageSignals } from '../contract';
import type { Timers } from './snapshot';

const nextTurn: (fn: () => void) => void =
  (globalThis as { setImmediate?: (fn: () => void) => void }).setImmediate ?? ((fn) => { setTimeout(fn, 0); });

/** Lets every pending promise chain run (two macrotask turns, without the timer clamp where the runtime allows). */
export async function settle(rounds = 2): Promise<void> {
  for (let i = 0; i < rounds; i++) await new Promise<void>((r) => nextTurn(r));
}

interface Pending { id: number; at: number; seq: number; fn: () => void }

/** A clock that moves only when told; its timers fire in time order while it moves. */
export class ManualClock {
  private queue: Pending[] = [];
  private nextId = 1;
  private seq = 0;

  constructor(public t: number) {}

  readonly now = (): number => this.t;

  readonly timers: Timers = {
    set: (fn, ms) => {
      const id = this.nextId++;
      this.queue.push({ id, at: this.t + Math.max(0, ms), seq: this.seq++, fn });
      return id;
    },
    clear: (id) => {
      this.queue = this.queue.filter((p) => p.id !== id);
    },
  };

  /** Timers still waiting. */
  pending(): number {
    return this.queue.length;
  }

  /** The time of the earliest waiting timer, or null. */
  nextAt(): number | null {
    return this.queue.length ? Math.min(...this.queue.map((p) => p.at)) : null;
  }

  /** Moves the clock by `ms`, firing due timers in order and letting promises settle after each. */
  async advance(ms: number): Promise<void> {
    const end = this.t + ms;
    await settle();
    for (;;) {
      const due = this.queue.filter((p) => p.at <= end).sort((a, b) => a.at - b.at || a.seq - b.seq)[0];
      if (!due) break;
      this.queue = this.queue.filter((p) => p !== due);
      this.t = Math.max(this.t, due.at);
      due.fn();
      await settle();
    }
    this.t = end;
    await settle();
  }

  /** Sets the clock without firing anything (a clock set back or forward). */
  jump(to: number): void {
    this.t = to;
  }
}

/** One storage shared by several tabs, with storage events to the other tabs and an optional quota in characters. */
export class StorageHub {
  readonly data = new Map<string, string>();
  quota = Infinity;
  /** Keys whose writes fail with a quota error regardless of size. */
  readonly full = new Set<string>();
  private tabs: { storage: Storage; listeners: Set<(key: string | null) => void> }[] = [];

  private used(): number {
    let n = 0;
    for (const [k, v] of this.data) n += k.length + v.length;
    return n;
  }

  tab(): { storage: Storage; onStorage: (l: (key: string | null) => void) => () => void } {
    const listeners = new Set<(key: string | null) => void>();
    const self = { storage: null as unknown as Storage, listeners };
    const hub = this;
    const notifyOthers = (key: string | null): void => {
      for (const t of hub.tabs) {
        if (t === self) continue;
        for (const l of [...t.listeners]) queueMicrotask(() => l(key));
      }
    };
    const storage = {
      get length() { return hub.data.size; },
      key: (i: number) => [...hub.data.keys()][i] ?? null,
      getItem: (k: string) => (hub.data.has(k) ? hub.data.get(k)! : null),
      setItem: (k: string, v: string) => {
        const before = hub.data.get(k);
        const after = hub.used() - (before != null ? k.length + before.length : 0) + k.length + v.length;
        if (hub.full.has(k) || after > hub.quota) throw new DOMException('quota exceeded', 'QuotaExceededError');
        hub.data.set(k, v);
        if (before !== v) notifyOthers(k);
      },
      removeItem: (k: string) => {
        if (!hub.data.has(k)) return;
        hub.data.delete(k);
        notifyOthers(k);
      },
      clear: () => {
        hub.data.clear();
        notifyOthers(null);
      },
    } as Storage;
    self.storage = storage;
    this.tabs.push(self);
    return {
      storage,
      onStorage: (l) => {
        listeners.add(l);
        return () => { listeners.delete(l); };
      },
    };
  }

  /** Closes a tab: it gets no more storage events. */
  close(storage: Storage): void {
    this.tabs = this.tabs.filter((t) => t.storage !== storage);
  }
}

/** Web Locks shared by the tabs of one fake browser; only the `ifAvailable` form is supported. */
export class FakeLocks {
  readonly held = new Set<string>();

  manager(): LockManager {
    const held = this.held;
    const m = {
      async request(name: string, a: unknown, b?: unknown): Promise<unknown> {
        const options = (typeof a === 'function' ? {} : a) as { ifAvailable?: boolean };
        const cb = (typeof a === 'function' ? a : b) as (lock: Lock | null) => unknown;
        if (held.has(name)) {
          if (options.ifAvailable) return cb(null);
          throw new Error('FakeLocks: only ifAvailable is supported');
        }
        held.add(name);
        try {
          return await cb({ name, mode: 'exclusive' } as Lock);
        } finally {
          held.delete(name);
        }
      },
      async query() {
        return { held: [], pending: [] };
      },
    };
    return m as unknown as LockManager;
  }
}

/** Page signals that tests switch by hand. */
export class FakePage implements PageSignals {
  isVisible = true;
  isOnline = true;
  private vis = new Set<() => void>();
  private onl = new Set<() => void>();

  constructor(private readonly storageSource: { onStorage: (l: (key: string | null) => void) => () => void } | null = null) {}

  visible(): boolean { return this.isVisible; }
  online(): boolean { return this.isOnline; }
  onVisibility(l: () => void): () => void {
    this.vis.add(l);
    return () => { this.vis.delete(l); };
  }
  onOnline(l: () => void): () => void {
    this.onl.add(l);
    return () => { this.onl.delete(l); };
  }
  onStorage(l: (key: string | null) => void): () => void {
    return this.storageSource ? this.storageSource.onStorage(l) : () => {};
  }
  setVisible(v: boolean): void {
    this.isVisible = v;
    for (const l of [...this.vis]) l();
  }
  setOnline(v: boolean): void {
    this.isOnline = v;
    for (const l of [...this.onl]) l();
  }
}

export interface FetchCall { url: string; init: RequestInit | undefined; at: number }
/** What a fake answers: a response, an error to throw, or "hang" until the request is aborted. */
export type FakeAnswer = Response | Error | 'hang';

/** A fetch that records every call and answers through `handler`. */
export function fakeFetch(handler: (url: string, init: RequestInit | undefined, n: number) => FakeAnswer | Promise<FakeAnswer>, now: () => number = () => 0):
  typeof fetch & { calls: FetchCall[] } {
  const calls: FetchCall[] = [];
  const f = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
    calls.push({ url, init, at: now() });
    const a = await handler(url, init, calls.length);
    if (a === 'hang') {
      return new Promise<Response>((_, reject) => {
        const signal = init?.signal;
        if (!signal) return;
        if (signal.aborted) reject(new DOMException('aborted', 'AbortError'));
        signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
      });
    }
    if (a instanceof Error) throw a;
    return a;
  };
  return Object.assign(f as typeof fetch, { calls });
}

export const json = (body: string, status = 200): Response =>
  new Response(body, { status, headers: { 'Content-Type': 'application/json' } });
