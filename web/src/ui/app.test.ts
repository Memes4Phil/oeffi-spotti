// The app with a fake radar and a fake window (website.md 6.1, row D): route changes render the right view, focus
// goes to the page's h1, art choices are stable per slot, the title counts the NOW rows, <html lang> follows the
// language, refresh shows the waits, toasts go away, copy and activity reach the browser and the radar.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  DEFAULT_SETTINGS, h,
  type ArtChoice, type RadarState, type Radar, type RefreshResult, type Route, type Settings, type View, type ViewContext,
} from '../contract';
import { HEADER_SUBJECTS } from '../art/index';
import { fakeState } from '../../test/support/golden';
import { fakeDocument, fakeEvent } from '../../test/support/fakeDom';
import { feedView } from '../views/feed';
import { nowView } from '../views/now';
import { parseStopLabels, stopLabelsOf, type StopLabels } from './stopLabels';
import { ACTIVITY_MS, TOAST_MS, startApp, titleOf } from './app';

// ---------- fakes ----------

interface FakeRadar extends Radar {
  emit(next?: RadarState): void;
  readonly log: string[];
  listeners: number;
  refreshResult: Promise<RefreshResult>;
}

function fakeRadar(state: RadarState, settings: Partial<Settings> = {}): FakeRadar {
  let s = state;
  let set: Settings = { ...DEFAULT_SETTINGS, ...settings };
  const listeners = new Set<() => void>();
  const log: string[] = [];
  const r: FakeRadar = {
    log,
    get listeners() { return listeners.size; },
    set listeners(_v) { /* read only */ },
    refreshResult: Promise.resolve({ waits: [] }),
    emit(next) {
      if (next) s = next;
      for (const fn of [...listeners]) fn();
    },
    start() { log.push('start'); },
    stop() { log.push('stop'); },
    state: () => s,
    subscribe(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
    refresh() {
      log.push('refresh');
      return r.refreshResult;
    },
    settings: () => set,
    setSettings(patch) {
      log.push(`setSettings:${JSON.stringify(patch)}`);
      set = { ...set, ...patch };
    },
    clearLocalData() { log.push('clearLocalData'); },
    noteActivity() { log.push('activity'); },
  };
  return r;
}

type Listener = (ev: unknown) => void;

function fakeWindow(o: { hash?: string; language?: string; onLine?: boolean; clipboard?: boolean | 'fail' } = {}) {
  const doc = fakeDocument();
  let hash = o.hash ?? '';
  const listeners = new Map<string, Set<Listener>>();
  const fire = (type: string): void => {
    for (const fn of [...(listeners.get(type) ?? [])]) fn(fakeEvent(type));
  };
  const copied: string[] = [];
  const clipboard = o.clipboard === false ? undefined : {
    writeText: (text: string) => {
      copied.push(text);
      return o.clipboard === 'fail' ? Promise.reject(new Error('denied')) : Promise.resolve();
    },
  };
  const scrolls: number[] = [];
  const win = {
    document: doc,
    location: {
      get hash() { return hash === '#' ? '' : hash; },
      set hash(v: string) {
        const next = v.startsWith('#') ? v : `#${v}`;
        if (next === hash) return;
        hash = next;
        fire('hashchange');
      },
    },
    navigator: { language: o.language ?? 'de-AT', onLine: o.onLine ?? true, clipboard },
    addEventListener(type: string, fn: Listener) {
      (listeners.get(type) ?? listeners.set(type, new Set()).get(type)!).add(fn);
    },
    removeEventListener(type: string, fn: Listener) {
      listeners.get(type)?.delete(fn);
    },
    setTimeout: (fn: () => void, ms: number) => setTimeout(fn, ms) as unknown as number,
    clearTimeout: (id: number) => clearTimeout(id),
    scrollTo: (_x: number, y: number) => scrolls.push(y),
  };
  const root = doc.createElement('div');
  doc.body.appendChild(root);
  return { win: win as unknown as Window, doc, root: root as HTMLElement, fire, copied, scrolls, count: (type: string) => listeners.get(type)?.size ?? 0 };
}

/** Lets the app's batched render run. */
const tick = async (): Promise<void> => {
  for (let i = 0; i < 3; i++) await Promise.resolve();
};

/** Plain views that name their route and keep the context they were given. */
function testViews(seen: { ctx: ViewContext | null; art: ArtChoice[] }): Record<Route['name'], View> {
  const view = (name: string): View => (state, ctx) => {
    seen.ctx = ctx;
    seen.art.push(ctx.art('header', HEADER_SUBJECTS));
    return h('div', { key: name, class: `page-${name}` },
      h('h1', null, `Seite ${name}`),
      h('button', { type: 'button', class: 'x' }, 'x'),
      h('p', { class: 'count' }, String(state.version)));
  };
  return { now: view('now'), feed: view('feed'), incident: view('incident'), report: view('report'), more: view('more') };
}

let stops: (() => void)[] = [];
afterEach(() => {
  for (const s of stops) s();
  stops = [];
  vi.useRealTimers();
});

function start(o: { hash?: string; settings?: Partial<Settings>; language?: string; onLine?: boolean; clipboard?: boolean | 'fail'; views?: Record<Route['name'], View>; rng?: () => number; stopLabels?: () => Promise<StopLabels> } = {}) {
  const w = fakeWindow(o);
  const radar = fakeRadar(fakeState(), o.settings);
  const seen = { ctx: null as ViewContext | null, art: [] as ArtChoice[] };
  let n = 0;
  const rng = o.rng ?? (() => ((n++ * 0.37) % 1));
  const app = startApp({ radar, root: w.root, views: o.views ?? testViews(seen), win: w.win, rng, stopLabels: o.stopLabels });
  stops.push(() => app.stop());
  return { ...w, radar, seen, app };
}

// ---------- tests ----------

describe('startApp', () => {
  it('renders the shell around the view of the current route at once', () => {
    const { root, doc } = start({ hash: '#/more' });
    expect(root.querySelector('header.topbar')).not.toBeNull();
    expect(root.querySelector('main h1')?.textContent).toBe('Seite more');
    expect(root.querySelector('nav [aria-current="page"]')?.getAttribute('href')).toBe('#/more');
    expect(doc.documentElement.getAttribute('lang')).toBe('de');
    expect(doc.title).toBe('(7) Öffi-Spotti');
  });

  it('hands the stop names to the views when they are loaded, and goes on without them', async () => {
    const labels = parseStopLabels('Am Platz;1');
    const { seen } = start({ stopLabels: () => Promise.resolve(labels) });
    expect(stopLabelsOf(seen.ctx!.ui).short([1])).toBe(null);
    await tick();
    expect(stopLabelsOf(seen.ctx!.ui).short([1])).toBe('Am Platz');
    const failed = start({ stopLabels: () => Promise.reject(new Error('offline')) });
    await tick();
    expect(failed.root.querySelector('main h1')?.textContent).toBe('Seite now');
  });

  it('a route change renders the other view and moves the focus to its h1', async () => {
    const { root, doc, win, scrolls } = start();
    expect(root.querySelector('main h1')?.textContent).toBe('Seite now');
    win.location.hash = '#/feed';
    await tick();
    const h1 = root.querySelector('main h1')!;
    expect(h1.textContent).toBe('Seite feed');
    expect(doc.activeElement).toBe(h1);
    expect(h1.getAttribute('tabindex')).toBe('-1');
    expect(scrolls).toEqual([0]);
    win.location.hash = '#/i/wl%3Alang%3AI1%40x';
    await tick();
    expect(root.querySelector('main h1')?.textContent).toBe('Seite incident');
    expect(doc.activeElement).toBe(root.querySelector('main h1'));
  });

  it('a feed filter in the address is no page change: the focus stays', async () => {
    const { root, doc, win } = start({ hash: '#/feed' });
    const button = root.querySelector('main button.x') as unknown as HTMLElement;
    button.focus();
    win.location.hash = '#/feed/PLANNED';
    await tick();
    expect(doc.activeElement).toBe(button);
  });

  it('art choices are stable per slot across renders; nextArt shows another', async () => {
    const { radar, seen } = start();
    radar.emit({ ...radar.state(), version: 2 });
    await tick();
    radar.emit({ ...radar.state(), version: 3 });
    await tick();
    expect(seen.art.length).toBe(3);
    expect(new Set(seen.art.map((a) => `${a.subject}/${a.style}`)).size).toBe(1);
    const before = seen.art.at(-1)!;
    seen.ctx!.nextArt('header', HEADER_SUBJECTS);
    await tick();
    const after = seen.art.at(-1)!;
    expect(after).not.toEqual(before);
    expect(HEADER_SUBJECTS).toContain(after.subject);
    // Another slot draws on its own.
    const other = seen.ctx!.art('allclear', ['allclear']);
    expect(other.subject).toBe('allclear');
    expect(seen.ctx!.art('allclear', ['allclear'])).toBe(other);
  });

  it('the art style setting is followed', async () => {
    const { seen, radar } = start({ settings: { artStyle: 'lines' } });
    expect(seen.art[0]!.style).toBe('lines');
    seen.ctx!.setSetting('artStyle', 'blocks');
    expect(radar.log).toContain('setSettings:{"artStyle":"blocks"}');
    await tick();
    expect(seen.art.at(-1)!.style).toBe('blocks');
  });

  it('the radar re-renders the page; stop() ends it', async () => {
    const { radar, root, app } = start();
    radar.emit({ ...radar.state(), version: 9 });
    await tick();
    expect(root.querySelector('main .count')?.textContent).toBe('9');
    app.stop();
    expect(radar.listeners).toBe(0);
    radar.emit({ ...radar.state(), version: 10 });
    await tick();
    expect(root.querySelector('main .count')?.textContent).toBe('9');
  });

  it('the language: the setting, else the browser; <html lang> follows', async () => {
    const auto = start({ language: 'en-GB' });
    expect(auto.seen.ctx!.lang).toBe('en');
    expect(auto.doc.documentElement.getAttribute('lang')).toBe('en');
    auto.seen.ctx!.setSetting('lang', 'de');
    await tick();
    expect(auto.seen.ctx!.lang).toBe('de');
    expect(auto.doc.documentElement.getAttribute('lang')).toBe('de');
    expect(auto.root.querySelector('nav a')?.textContent).toBe('Aktuell');
  });

  it('the title counts the NOW rows; none without rows', () => {
    const state = fakeState();
    expect(titleOf(state)).toBe('(7) Öffi-Spotti');
    expect(titleOf({ ...state, board: { ...state.board, sections: state.board.sections.map((s) => ({ ...s, rows: [] })) } })).toBe('Öffi-Spotti');
    expect(titleOf(fakeState({ scenario: 'evening-20261212' }))).toBe('(4) Öffi-Spotti');
  });

  it('refresh: running, then the waits the radar names', async () => {
    const { radar, seen } = start();
    let resolve!: (r: RefreshResult) => void;
    radar.refreshResult = new Promise((r) => { resolve = r; });
    seen.ctx!.refresh();
    await tick();
    expect(radar.log).toContain('refresh');
    expect(seen.ctx!.ui['app.refresh']).toEqual({ running: true, waits: [] });
    resolve({ waits: [{ source: 'oebb', until: 123 }] });
    await tick();
    await tick();
    expect(seen.ctx!.ui['app.refresh']).toEqual({ running: false, waits: [{ source: 'oebb', until: 123 }] });
  });

  it('a toast shows in the live region and goes away', async () => {
    vi.useFakeTimers();
    const { seen, root } = start();
    seen.ctx!.toast('Text kopiert');
    await tick();
    expect(root.querySelector('.toast-region')?.textContent).toBe('Text kopiert');
    vi.advanceTimersByTime(TOAST_MS);
    await tick();
    expect(root.querySelector('.toast-region')?.textContent).toBe('');
  });

  it('copy writes to the clipboard and says whether it worked', async () => {
    const ok = start();
    await expect(ok.seen.ctx!.copy('Störung Linie 18')).resolves.toBe(true);
    expect(ok.copied).toEqual(['Störung Linie 18']);
    await expect(start({ clipboard: false }).seen.ctx!.copy('x')).resolves.toBe(false);
    await expect(start({ clipboard: 'fail' }).seen.ctx!.copy('x')).resolves.toBe(false);
  });

  it('user input reaches the radar, at most once per interval', () => {
    vi.useFakeTimers();
    vi.setSystemTime(1_000_000);
    const { fire, radar } = start();
    fire('pointerdown');
    fire('keydown');
    expect(radar.log.filter((l) => l === 'activity')).toHaveLength(1);
    vi.setSystemTime(1_000_000 + ACTIVITY_MS);
    fire('wheel');
    expect(radar.log.filter((l) => l === 'activity')).toHaveLength(2);
  });

  it('offline and online events switch the offline banner', async () => {
    const { fire, root } = start({ onLine: false });
    expect(root.querySelector('[data-banner="offline"]')).not.toBeNull();
    fire('online');
    await tick();
    expect(root.querySelector('[data-banner]')).toBeNull();
    fire('offline');
    await tick();
    expect(root.querySelector('[data-banner="offline"]')).not.toBeNull();
  });

  it('navigate, setUi and clearLocalData', async () => {
    const { seen, win, radar } = start();
    seen.ctx!.navigate({ name: 'report', incidentId: 'wl:x@1' });
    expect(win.location.hash).toBe('#/report/wl%3Ax%401');
    await tick();
    expect(seen.ctx!.route).toEqual({ name: 'report', incidentId: 'wl:x@1' });
    seen.ctx!.setUi('now.open.NOW', false);
    await tick();
    expect(seen.ctx!.ui['now.open.NOW']).toBe(false);
    seen.ctx!.clearLocalData();
    expect(radar.log).toContain('clearLocalData');
  });

  it('a view that throws leaves the frame, the snapshot time and the navigation', async () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => {});
    const broken: View = () => { throw new Error('boom'); };
    const views = { now: broken, feed: broken, incident: broken, report: broken, more: broken };
    const { root } = start({ views });
    expect(root.querySelector('.topbar__line')?.textContent).toContain('Stand 16:57');
    expect(root.querySelector('main h1')?.textContent).toBe('Diese Seite konnte nicht angezeigt werden.');
    expect(root.querySelectorAll('nav a')).toHaveLength(4);
    expect(error).toHaveBeenCalled();
    error.mockRestore();
  });

  it('stop() removes every window listener', () => {
    const { app, count } = start();
    expect(count('hashchange')).toBe(1);
    expect(count('pointerdown')).toBe(1);
    app.stop();
    for (const type of ['hashchange', 'pointerdown', 'keydown', 'wheel', 'touchstart', 'online', 'offline']) expect(count(type)).toBe(0);
  });
});

describe('startApp with the real pages', () => {
  const views = (): Record<Route['name'], View> => {
    const other: View = (_s, ctx) => h('div', { key: ctx.route.name }, h('h1', null, ctx.route.name));
    return { now: nowView, feed: feedView, incident: other, report: other, more: other };
  };

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
  });

  it('Aktuell and Feed render, keep the header art element across a data update, and react to taps', async () => {
    const { root, radar, win, doc } = start({ views: views() });
    expect(root.querySelectorAll('.board-section')).toHaveLength(4);
    const artEl = root.querySelector('.art');
    radar.emit({ ...radar.state(), version: 2 });
    await tick();
    expect(root.querySelector('.art')).toBe(artEl);
    // Fold the NOW section through its real button.
    (root.querySelector('.board-section--now .section-header__button') as unknown as { click(): void }).click();
    await tick();
    expect(root.querySelector('.board-section--now .card')).toBeNull();
    win.location.hash = '#/feed';
    await tick();
    expect(root.querySelector('main h1')?.textContent).toBe('Feed');
    expect(doc.activeElement).toBe(root.querySelector('main h1'));
    expect(root.querySelectorAll('.chip')).toHaveLength(4);
    (root.querySelectorAll('.chip')[1] as unknown as { click(): void }).click();
    expect(radar.log).toContain('setSettings:{"feedFilter":"DISRUPTIONS"}');
  });
});
