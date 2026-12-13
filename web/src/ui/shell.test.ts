// The shell (website.md 5.2): the Wiener Linien snapshot time on every page, at most one banner by priority, the
// four tabs, the toast region and the live region for source states.
import { describe, expect, it } from 'vitest';
import { WORKFLOW_URL, findAll, h, textOf, type Route, type VNode } from '../contract';
import { DEFAULT_NOW, fakeCtx, fakeState } from '../../test/support/golden';
import { fakeDocument } from '../../test/support/fakeDom';
import { render } from './dom';
import { UI_OFFLINE, UI_TOAST, shell } from './shell';

const page = h('div', { class: 'test-page' }, h('h1', null, 'Seite'));
const byClass = (n: VNode, cls: string): VNode[] => findAll(n, (x) => String(x.attrs.class ?? '').split(' ').includes(cls));
const one = (n: VNode, cls: string): VNode => {
  const list = byClass(n, cls);
  expect(list).toHaveLength(1);
  return list[0]!;
};
const MIN = 60_000;

const ROUTES: Route[] = [
  { name: 'now' }, { name: 'feed', filter: null }, { name: 'incident', id: 'x' }, { name: 'report', incidentId: null }, { name: 'more' },
];

describe('top bar', () => {
  it('shows the Wiener Linien Stand on every page, and opens Mehr', () => {
    const state = fakeState({ now: DEFAULT_NOW + 7 * MIN });
    for (const route of ROUTES) {
      const v = shell(state, fakeCtx({ route, now: state.now }), page);
      const top = one(v, 'topbar');
      expect(top.tag).toBe('header');
      expect(textOf(top)).toContain('Störungsradar Wien');
      const stand = one(v, 'topbar__stand');
      expect(stand.attrs.href).toBe('#/more');
      expect(textOf(stand)).toBe('WLWiener Linien Stand 16:57 · vor 7 min');
    }
  });

  it('says the state when the snapshot is not fresh, and English in English', () => {
    const late = fakeState({ now: DEFAULT_NOW + 34 * MIN, wl: { freshness: 'DELAYED' } });
    expect(textOf(one(shell(late, fakeCtx({ now: late.now }), page), 'topbar__line'))).toBe(' verzögert · Stand 16:57 · vor 34 min');
    const en = shell(late, fakeCtx({ now: late.now, lang: 'en' }), page);
    expect(textOf(one(en, 'topbar__line'))).toBe(' delayed · as of 16:57 · 34 min ago');
    expect(textOf(one(en, 'topbar__title'))).toBe('Disruption radar Vienna');
    expect(one(en, 'topbar__stand').attrs.class).toContain('topbar__stand--warn');
  });

  it('before the first load it says so instead of a time', () => {
    const state = fakeState({
      wl: { freshness: 'NO_DATA_YET', state: null, lastOkAt: null, lastAttemptAt: null, snapshot: null },
    });
    expect(textOf(one(shell(state, fakeCtx(), page), 'topbar__line'))).toBe(' Snapshot wird geladen …');
  });

  it('keeps the Stand of a cached window when loading failed', () => {
    const state = fakeState({ wl: { freshness: 'LOAD_FAILED', why: 'http_404' } });
    expect(textOf(one(shell(state, fakeCtx(), page), 'topbar__line'))).toContain('Stand 16:57');
  });
});

describe('banner', () => {
  const banners = (v: VNode): VNode[] => byClass(v, 'banner');

  it('none while everything is fine', () => {
    expect(banners(shell(fakeState(), fakeCtx(), page))).toEqual([]);
  });

  it('at most one, by priority: job stopped, load failed, ÖBB blocked, offline', () => {
    const ctxOffline = fakeCtx({ ui: { [UI_OFFLINE]: true } });
    const all = fakeState({ wl: { freshness: 'JOB_STOPPED' }, oebb: { freshness: 'BLOCKED' } });
    const v1 = shell(all, ctxOffline, page);
    expect(banners(v1)).toHaveLength(1);
    expect(banners(v1)[0]!.attrs['data-banner']).toBe('job-stopped');
    expect(textOf(banners(v1)[0]!)).toContain('Der Snapshot-Job für Wiener Linien hat seit 16:57 nichts aufgezeichnet.');
    const link = findAll(v1, (n) => n.tag === 'a' && n.attrs.href === WORKFLOW_URL)[0]!;
    expect(link.attrs.target).toBe('_blank');
    expect(link.attrs.rel).toBe('noopener noreferrer');

    const failed = shell(fakeState({ wl: { freshness: 'LOAD_FAILED', why: 'http_404' }, oebb: { freshness: 'BLOCKED' } }), ctxOffline, page);
    expect(banners(failed)).toHaveLength(1);
    expect(textOf(banners(failed)[0]!)).toBe('Der Wiener-Linien-Snapshot ist nicht ladbar (http_404). ÖBB läuft weiter, die App ist nicht betroffen.');

    const schema = shell(fakeState({ wl: { freshness: 'LOAD_FAILED', why: 'schema_2' } }), fakeCtx(), page);
    expect(textOf(banners(schema)[0]!)).toBe('Die Daten haben ein neueres Format. Bitte die Seite neu laden.');

    const blocked = shell(fakeState({ oebb: { freshness: 'BLOCKED' } }), ctxOffline, page);
    expect(banners(blocked)).toHaveLength(1);
    expect(textOf(banners(blocked)[0]!)).toContain('ÖBB lässt Abrufe aus dem Browser nicht mehr zu');

    const offline = shell(fakeState(), ctxOffline, page);
    expect(banners(offline)).toHaveLength(1);
    expect(banners(offline)[0]!.attrs['data-banner']).toBe('offline');
  });

  it('a window from the browser cache counts as offline', () => {
    const base = fakeState();
    const cached = fakeState({ wl: { snapshot: { ...base.health.wl.snapshot!, fromCache: true } } });
    expect(banners(shell(cached, fakeCtx(), page))[0]!.attrs['data-banner']).toBe('offline');
  });
});

describe('navigation, landmarks and live regions', () => {
  it('four tabs with the app words, the current one marked', () => {
    const v = shell(fakeState(), fakeCtx({ route: { name: 'feed', filter: 'PLANNED' } }), page);
    const nav = findAll(v, (n) => n.tag === 'nav')[0]!;
    expect(nav.attrs['aria-label']).toBe('Hauptnavigation');
    const links = findAll(nav, (n) => n.tag === 'a');
    expect(links.map((l) => l.attrs.href)).toEqual(['#/', '#/feed', '#/report', '#/more']);
    expect(links.map((l) => textOf(l))).toEqual(['Aktuell', 'Feed', 'Melden', 'Mehr']);
    expect(links.map((l) => l.attrs['aria-current'] ?? null)).toEqual([null, 'page', null, null]);
    const en = findAll(shell(fakeState(), fakeCtx({ lang: 'en', route: { name: 'more' } }), page), (n) => n.tag === 'nav')[0]!;
    expect(findAll(en, (n) => n.tag === 'a').map((l) => textOf(l))).toEqual(['Now', 'Feed', 'Report', 'More']);
  });

  it('no tab is current on a detail page; the report tab on the hub with an incident', () => {
    const current = (route: Route) => findAll(shell(fakeState(), fakeCtx({ route }), page), (n) => n.attrs['aria-current'] === 'page').map((n) => n.attrs.href);
    expect(current({ name: 'incident', id: 'x' })).toEqual([]);
    expect(current({ name: 'report', incidentId: 'x' })).toEqual(['#/report']);
  });

  it('header, main and nav around the page', () => {
    const v = shell(fakeState(), fakeCtx(), page);
    expect(v.children.map((c) => (typeof c === 'string' ? c : c.tag))).toEqual(['header', 'main', 'nav', 'div', 'div']);
    const main = findAll(v, (n) => n.tag === 'main')[0]!;
    expect(main.children[0]).toBe(page);
  });

  it('the toast and the source states are polite live regions', () => {
    const v = shell(fakeState(), fakeCtx({ ui: { [UI_TOAST]: 'Text kopiert' } }), page);
    const toast = one(v, 'toast-region');
    expect(toast.attrs['aria-live']).toBe('polite');
    expect(toast.attrs.role).toBe('status');
    expect(textOf(toast)).toBe('Text kopiert');
    expect(textOf(one(shell(fakeState(), fakeCtx(), page), 'toast-region'))).toBe('');
    const live = findAll(v, (n) => n.attrs['aria-live'] === 'polite' && n.attrs.class === 'vh')[0]!;
    expect(textOf(live)).toBe('Wiener Linien: aktuell. ÖBB: aktuell.');
    const off = shell(fakeState({ oebb: { freshness: 'OFF' } }), fakeCtx(), page);
    expect(textOf(findAll(off, (n) => n.attrs['aria-live'] === 'polite' && n.attrs.class === 'vh')[0]!)).toBe('Wiener Linien: aktuell. ÖBB: aus.');
  });

  it('renders into a document with every link kept', () => {
    const doc = fakeDocument();
    const root = doc.createElement('div');
    doc.body.appendChild(root);
    render(root, shell(fakeState({ wl: { freshness: 'JOB_STOPPED' } }), fakeCtx(), page));
    const hrefs = Array.from(root.querySelectorAll('a')).map((a) => a.getAttribute('href'));
    expect(hrefs).toEqual(['#/more', WORKFLOW_URL, '#/', '#/feed', '#/report', '#/more']);
    expect(root.querySelector('main .test-page h1')?.textContent).toBe('Seite');
  });
});
