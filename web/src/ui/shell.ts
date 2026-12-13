// The frame around every page (website.md 5.2): the sticky top bar with the Wiener Linien snapshot time (the
// phase 3 check: it is visible on every page), at most one banner, the page, the bottom navigation and the toast.
// Pure: (state, ctx, page) => VNode.
import '../styles/shell.css';
import {
  WORKFLOW_URL, h, hrefOf,
  type Child, type RadarState, type Route, type SourceKey, type SourceView, type ViewContext, type VNode,
} from '../contract';
import { kit } from '../i18n/kit';
import { shellWords } from '../i18n/site-shell';
import { appString } from '../i18n/strings';
import { freshnessDot, icon, vh, type IconName } from './atoms';
import * as labels from './labels';
import { moment } from './time';

/** Keys of the per-visit UI state that the app writes and the shell reads. */
export const UI_TOAST = 'app.toast';
export const UI_OFFLINE = 'app.offline';
/** Written by the app around "Aktualisieren": whether it runs, and the waits the radar's gates impose. */
export const UI_REFRESH = 'app.refresh';
export interface RefreshUi { running: boolean; waits: readonly { source: SourceKey; until: number }[] }

interface Tab { name: Route['name']; route: Route; icon: IconName; label: (ctx: ViewContext) => string }

/** Four tabs, as the app's bottom bar plus the site's report hub. */
const TABS: readonly Tab[] = [
  { name: 'now', route: { name: 'now' }, icon: 'now', label: (c) => appString(c.lang, 'nav_now') },
  { name: 'feed', route: { name: 'feed', filter: null }, icon: 'feed', label: (c) => appString(c.lang, 'nav_feed') },
  { name: 'report', route: { name: 'report', incidentId: null }, icon: 'report', label: (c) => shellWords(c.lang, 'nav.report') },
  { name: 'more', route: { name: 'more' }, icon: 'more', label: (c) => appString(c.lang, 'nav_more') },
];

/** Classes that colour a freshness line: only FRESH looks fine. */
export function freshnessTone(v: SourceView): 'fresh' | 'warn' | 'bad' | 'muted' {
  switch (v.freshness) {
    case 'FRESH': return 'fresh';
    case 'DELAYED':
    case 'STALE':
    case 'PARTIAL': return 'warn';
    case 'REFUSED':
    case 'NO_ANSWER':
    case 'LOAD_FAILED':
    case 'BLOCKED':
    case 'JOB_STOPPED': return 'bad';
    case 'NO_DATA_YET':
    case 'OFF': return 'muted';
  }
}

/** True when the page knows it is offline: the browser said so, or the window came from the browser's cache. */
export function isOffline(state: RadarState, ctx: ViewContext): boolean {
  return ctx.ui[UI_OFFLINE] === true || state.health.wl.snapshot?.fromCache === true;
}

export function shell(state: RadarState, ctx: ViewContext, page: VNode): VNode {
  const toast = typeof ctx.ui[UI_TOAST] === 'string' ? (ctx.ui[UI_TOAST] as string) : null;
  return h('div', { key: 'app', class: 'app' },
    topBar(state, ctx),
    banner(state, ctx),
    h('main', { key: 'main', id: 'main', class: 'app__main' }, page),
    bottomNav(ctx),
    // Polite live regions only for the copy toast and for changes of a source's state (5.12).
    h('div', { key: 'toast', class: 'toast-region', role: 'status', 'aria-live': 'polite', 'aria-atomic': 'true' },
      toast ? h('span', { class: 'toast' }, toast) : null),
    h('div', { key: 'live', class: 'vh', 'aria-live': 'polite', 'aria-atomic': 'true' }, liveText(state, ctx)),
  );
}

/** "STÖRUNGSRADAR WIEN" and, at the right, "WL Stand 14:05 · vor 7 min"; the time opens Mehr. */
function topBar(state: RadarState, ctx: ViewContext): VNode {
  const wl = state.health.wl;
  const short = appString(ctx.lang, 'source_wl_short');
  return h('header', { key: 'top', class: 'topbar' },
    h('div', { class: 'topbar__inner' },
      h('span', { class: 'topbar__title' }, appString(ctx.lang, 'top_line')),
      h('a', { class: `topbar__stand topbar__stand--${freshnessTone(wl)}`, href: hrefOf({ name: 'more' }), title: shellWords(ctx.lang, 'top.details') },
        freshnessDot(wl.freshness),
        h('span', { class: 'topbar__source', 'aria-hidden': 'true' }, short),
        vh(labels.source('wl', ctx.lang)),
        h('span', { class: 'topbar__line tnum' }, ' ', labels.freshnessLine(wl, ctx.now, ctx.lang)))));
}

/** At most one banner, by priority: the job stopped, the snapshot not loadable, ÖBB blocked, offline. */
function banner(state: RadarState, ctx: ViewContext): VNode | null {
  const { wl, oebb } = state.health;
  const lang = ctx.lang;
  if (wl.freshness === 'JOB_STOPPED') {
    const since = wl.lastAttemptAt != null ? moment(wl.lastAttemptAt, ctx.now, lang) : '?';
    return bannerBox('bad', 'job-stopped',
      h('p', null, kit(lang, 'banner.jobStopped', since)),
      h('p', { class: 'banner__hint' }, kit(lang, 'banner.jobStoppedFix')),
      h('a', { class: 'banner__link', href: WORKFLOW_URL, target: '_blank', rel: 'noopener noreferrer' },
        kit(lang, 'banner.workflowLink'), ' ', icon('external'), vh(`(${kit(lang, 'ui.external')})`)));
  }
  if (wl.freshness === 'LOAD_FAILED') {
    const why = wl.why ?? '';
    return why.startsWith('schema_')
      ? bannerBox('warn', 'schema', h('p', null, kit(lang, 'banner.schema')))
      : bannerBox('bad', 'load-failed', h('p', null, kit(lang, 'banner.loadFailed', why || '?')));
  }
  if (oebb.freshness === 'BLOCKED') return bannerBox('bad', 'blocked', h('p', null, kit(lang, 'banner.blocked')));
  if (isOffline(state, ctx)) return bannerBox('warn', 'offline', h('p', null, kit(lang, 'banner.offline')));
  return null;
}

function bannerBox(tone: 'bad' | 'warn', id: string, ...children: Child[]): VNode {
  return h('div', { key: 'banner', class: `banner banner--${tone}`, 'data-banner': id }, h('div', { class: 'banner__inner' }, children));
}

function bottomNav(ctx: ViewContext): VNode {
  return h('nav', { key: 'nav', class: 'bottomnav', 'aria-label': shellWords(ctx.lang, 'nav.label') },
    h('ul', { class: 'bottomnav__list' },
      TABS.map((t) => {
        const active = ctx.route.name === t.name;
        return h('li', { key: t.name, class: 'bottomnav__item' },
          h('a', {
            class: `bottomnav__link${active ? ' bottomnav__link--active' : ''}`,
            href: hrefOf(t.route),
            'aria-current': active ? 'page' : undefined,
          },
          h('span', { class: 'bottomnav__icon' }, icon(t.icon)),
          h('span', { class: 'bottomnav__label' }, t.label(ctx))));
      })));
}

/** The state words of both sources, without times, so that it changes only when a state changes. */
function liveText(state: RadarState, ctx: ViewContext): string {
  const { wl, oebb } = state.health;
  return [wl, oebb].map((v) => shellWords(ctx.lang, 'live.source', labels.source(v.source, ctx.lang), labels.freshnessState(v, ctx.lang))).join(' ');
}
