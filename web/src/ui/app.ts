// The page's program (website.md 5.1, 5.2): it renders the radar's state through the shell and the view of the
// current route, and builds the ViewContext the views talk to: per-visit UI state, settings, navigation, refresh,
// copy, toasts and stable art choices. It also keeps the document title, <html lang>, the focus on route changes
// and the activity signal of the ÖBB cadence. The radar, the views and the window come in, so tests use fakes.
import {
  h, hrefOf,
  type ArtChoice, type ArtSubject, type Lang, type Radar, type RadarState, type Route, type Settings, type View,
  type ViewContext, type VNode,
} from '../contract';
import { pick } from '../art/index';
import { shellWords } from '../i18n/site-shell';
import { resolveLang } from '../i18n/strings';
import { render } from './dom';
import { currentRoute, go, onRoute } from './router';
import { UI_STOP_LABELS, type StopLabels } from './stopLabels';
import { UI_OFFLINE, UI_REFRESH, UI_TOAST, shell, type RefreshUi } from './shell';

export interface AppDeps { radar: Radar; root: HTMLElement; views: Record<Route['name'], View>; win: Window; rng?: () => number; stopLabels?: () => Promise<StopLabels> }

/** How long a toast stays. */
export const TOAST_MS = 4_000;
/** Activity is passed on at most this often (the radar only needs to know about the last 15 minutes). */
export const ACTIVITY_MS = 10_000;
export const APP_NAME = 'Öffi-Spotti';

/** "(3) Öffi-Spotti" with the number of rows in the NOW section; the bare name when there are none. */
export function titleOf(state: RadarState): string {
  const n = state.board.sections.find((s) => s.id === 'NOW')?.rows.length ?? 0;
  return n > 0 ? `(${n}) ${APP_NAME}` : APP_NAME;
}

/** A route change that moves focus: another page, or another incident or report; a feed filter is not one. */
const routeKey = (r: Route): string => (r.name === 'feed' ? 'feed' : hrefOf(r));

export function startApp(deps: AppDeps): { stop(): void } {
  const { radar, root, views, win } = deps;
  const rng = deps.rng ?? Math.random;
  const doc = root.ownerDocument;
  const ui: Record<string, unknown> = {};
  const arts = new Map<string, ArtChoice>();
  const cleanups: (() => void)[] = [];
  let route = currentRoute(win);
  let focusPending = false;
  let scheduled = false;
  let stopped = false;
  let toastTimer: number | null = null;
  let lastActivity = -Infinity;

  const setTimer = (fn: () => void, ms: number): number => win.setTimeout(fn, ms);
  const clearTimer = (id: number): void => win.clearTimeout(id);

  const settings = (): Settings => radar.settings();
  const langOf = (s: Settings): Lang => resolveLang(s.lang, win.navigator?.language);
  const styleFits = (c: ArtChoice, s: Settings): boolean => s.artStyle === 'random' || c.style === s.artStyle;

  const schedule = (): void => {
    if (scheduled || stopped) return;
    scheduled = true;
    queueMicrotask(() => {
      scheduled = false;
      if (!stopped) draw();
    });
  };

  const setUi = (key: string, value: unknown): void => {
    ui[key] = value;
    schedule();
  };

  const toast = (text: string): void => {
    if (toastTimer != null) clearTimer(toastTimer);
    setUi(UI_TOAST, text);
    toastTimer = setTimer(() => {
      toastTimer = null;
      setUi(UI_TOAST, null);
    }, TOAST_MS);
  };

  const copy = async (text: string): Promise<boolean> => {
    try {
      const clip = win.navigator?.clipboard;
      if (!clip) return false;
      await clip.writeText(text);
      return true;
    } catch {
      return false;
    }
  };

  const refresh = (): void => {
    const running: RefreshUi = { running: true, waits: [] };
    setUi(UI_REFRESH, running);
    radar.refresh().then(
      (res) => setUi(UI_REFRESH, { running: false, waits: res.waits } satisfies RefreshUi),
      () => setUi(UI_REFRESH, { running: false, waits: [] } satisfies RefreshUi),
    );
  };

  const art = (slot: string, subjects: readonly ArtSubject[]): ArtChoice => {
    const s = settings();
    let c = arts.get(slot);
    if (!c || !subjects.includes(c.subject) || !styleFits(c, s)) {
      c = pick(subjects, s.artStyle, rng);
      arts.set(slot, c);
    }
    return c;
  };

  const context = (state: RadarState): ViewContext => {
    const s = settings();
    return {
      route,
      lang: langOf(s),
      now: state.now,
      settings: s,
      ui,
      setUi,
      setSetting: <K extends keyof Settings>(key: K, value: Settings[K]) => {
        radar.setSettings({ [key]: value } as Partial<Settings>);
        schedule();
      },
      navigate: (r: Route) => go(win, r),
      refresh,
      copy,
      toast,
      art,
      nextArt: (slot: string, subjects: readonly ArtSubject[]) => {
        arts.set(slot, pick(subjects, settings().artStyle, rng, arts.get(slot) ?? null));
        schedule();
      },
      clearLocalData: () => {
        radar.clearLocalData();
        schedule();
      },
    };
  };

  function page(state: RadarState, ctx: ViewContext): VNode {
    try {
      return views[route.name](state, ctx);
    } catch (e) {
      // A page that fails to draw must not take the frame, the snapshot time or the navigation with it.
      console.error(e);
      return h('div', { key: 'error', class: 'page page--error' },
        h('h1', { tabindex: '-1' }, shellWords(ctx.lang, 'error.title')),
        h('p', null, shellWords(ctx.lang, 'error.hint')));
    }
  }

  function draw(): void {
    const state = radar.state();
    const ctx = context(state);
    render(root, shell(state, ctx, page(state, ctx)));
    doc.documentElement?.setAttribute('lang', ctx.lang);
    const title = titleOf(state);
    if (doc.title !== title) doc.title = title;
    if (focusPending) {
      focusPending = false;
      const h1 = root.querySelector('main h1') ?? root.querySelector('h1');
      if (h1) {
        if (!h1.hasAttribute('tabindex')) h1.setAttribute('tabindex', '-1');
        (h1 as HTMLElement).focus();
      }
    }
  }

  cleanups.push(radar.subscribe(schedule));
  cleanups.push(onRoute(win, (r) => {
    const moved = routeKey(r) !== routeKey(route);
    route = r;
    if (moved) {
      focusPending = true;
      if (typeof win.scrollTo === 'function') win.scrollTo(0, 0);
    }
    schedule();
  }));

  const listen = (type: string, fn: () => void): void => {
    win.addEventListener(type, fn, { passive: true });
    cleanups.push(() => win.removeEventListener(type, fn));
  };
  const activity = (): void => {
    const t = Date.now();
    if (t - lastActivity < ACTIVITY_MS) return;
    lastActivity = t;
    radar.noteActivity();
  };
  for (const type of ['pointerdown', 'keydown', 'wheel', 'touchstart']) listen(type, activity);
  ui[UI_OFFLINE] = win.navigator?.onLine === false;
  listen('online', () => setUi(UI_OFFLINE, false));
  listen('offline', () => setUi(UI_OFFLINE, true));

  draw();
  // Without the names the pages show the number of stops.
  deps.stopLabels?.().then((labels) => setUi(UI_STOP_LABELS, labels), () => undefined);

  return {
    stop() {
      stopped = true;
      if (toastTimer != null) clearTimer(toastTimer);
      for (const fn of cleanups.splice(0)) fn();
    },
  };
}

