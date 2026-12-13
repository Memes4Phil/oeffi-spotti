// Hash routes (website.md 5.1): every route survives a round trip through the window's hash.
import { describe, expect, it } from 'vitest';
import { hrefOf, parseHash, type Route } from '../contract';
import { currentRoute, go, onRoute } from './router';

/** A window with a hash that fires "hashchange" when it changes, as a browser does. */
function fakeWindow(initial = ''): Window & { readonly fired: number } {
  let hash = initial;
  let fired = 0;
  const listeners = new Map<string, Set<() => void>>();
  const win = {
    get fired() { return fired; },
    location: {
      get hash() { return hash === '#' ? '' : hash; },
      set hash(v: string) {
        const next = v === '' || v.startsWith('#') ? v : `#${v}`;
        if (next === hash) return;
        hash = next;
        fired++;
        for (const fn of listeners.get('hashchange') ?? []) fn();
      },
    },
    addEventListener(type: string, fn: () => void) {
      (listeners.get(type) ?? listeners.set(type, new Set()).get(type)!).add(fn);
    },
    removeEventListener(type: string, fn: () => void) {
      listeners.get(type)?.delete(fn);
    },
  };
  return win as unknown as Window & { readonly fired: number };
}

const ROUTES: Route[] = [
  { name: 'now' },
  { name: 'feed', filter: null },
  { name: 'feed', filter: 'ALL' },
  { name: 'feed', filter: 'DISRUPTIONS' },
  { name: 'feed', filter: 'PLANNED' },
  { name: 'feed', filter: 'FACILITIES' },
  { name: 'incident', id: 'wl:lang:I20261212-0029@20261212T155738Z' },
  { name: 'incident', id: 'oebb:him:9000006@20261212T150000Z' },
  { name: 'incident', id: 'a/b c?d#e' },
  { name: 'report', incidentId: null },
  { name: 'report', incidentId: 'wl:lift:ftazS_1017625@20261212T155738Z' },
  { name: 'more' },
];

describe('router', () => {
  it('every route survives go and currentRoute', () => {
    const win = fakeWindow();
    for (const r of ROUTES) {
      go(win, r);
      expect(currentRoute(win)).toEqual(r);
      expect(parseHash(hrefOf(r))).toEqual(r);
    }
  });

  it('an empty or unknown hash is the start page', () => {
    expect(currentRoute(fakeWindow(''))).toEqual({ name: 'now' });
    expect(currentRoute(fakeWindow('#'))).toEqual({ name: 'now' });
    expect(currentRoute(fakeWindow('#/nirgends'))).toEqual({ name: 'now' });
    expect(currentRoute(fakeWindow('#/feed/UNBEKANNT'))).toEqual({ name: 'feed', filter: null });
    expect(currentRoute(fakeWindow('#/i/'))).toEqual({ name: 'now' });
  });

  it('onRoute reports hash changes until it is unsubscribed', () => {
    const win = fakeWindow('#/');
    const seen: Route[] = [];
    const off = onRoute(win, (r) => seen.push(r));
    go(win, { name: 'feed', filter: null });
    go(win, { name: 'more' });
    off();
    go(win, { name: 'now' });
    expect(seen).toEqual([{ name: 'feed', filter: null }, { name: 'more' }]);
  });

  it('go does nothing when the route is already shown', () => {
    const win = fakeWindow('#/more');
    go(win, { name: 'more' });
    expect(win.fired).toBe(0);
    go(win, { name: 'now' });
    expect(win.location.hash).toBe('#/');
    expect(win.fired).toBe(1);
  });
});
