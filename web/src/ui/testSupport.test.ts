// The test support that the view tests build on (web/test/support): it must give a coherent RadarState and a
// ViewContext that records what a view asked for.
import { describe, expect, it } from 'vitest';
import type { BoardJson, FeedEventJson, IncidentJson } from '../contract';
import { DEFAULT_NOW, fakeCtx, fakeSource, fakeState, golden, trackedScenarios } from '../../test/support/golden';
import { fakeDocument } from '../../test/support/fakeDom';

describe('golden()', () => {
  it('reads the expected files of tracked scenarios and refuses the ÖBB folder', () => {
    expect(golden<BoardJson>('pc-1657', 'board.json').asOf).toBe('2026-12-12T16:57:38.000+01:00');
    expect(trackedScenarios()).toContain('gap-1657-2123');
    expect(trackedScenarios()).not.toContain('oebb');
    expect(() => golden('oebb/anything', 'board.json')).toThrow();
    expect(() => golden('../expected/pc-1657', 'board.json')).toThrow();
  });
});

describe('fakeState()', () => {
  it('defaults to pc-1657 at its board time, both sources FRESH, no notice', () => {
    const s = fakeState();
    expect(s.now).toBe(DEFAULT_NOW);
    expect(s.board.sections.map((x) => x.id)).toEqual(['NOW', 'PLANNED', 'FACILITIES', 'LONG_RUNNING']);
    expect(s.health.wl.freshness).toBe('FRESH');
    expect(s.health.wl.via).toBe('snapshot');
    expect(s.health.wl.snapshot).not.toBeNull();
    expect(s.health.wl.lastOkAt).toBe(DEFAULT_NOW);
    expect(s.health.wl.state?.lastItemCount).toBe(113);
    expect(s.health.oebb.via).toBe('browser');
    expect(s.health.oebb.snapshot).toBeNull();
    expect(s.allFresh).toBe(true);
    expect(s.notice).toEqual({ kind: 'NONE' });
    expect(s.lastVisitAt).toBeNull();
    expect(s.stations).toEqual({});
  });

  it('finds incidents by id and key, and their events oldest first', () => {
    const s = fakeState({ scenario: 's8-line31-order' });
    const incidents = golden<IncidentJson[]>('s8-line31-order', 'incidents.json');
    const one = incidents[0]!;
    expect(s.incident(one.id)).toBe(one);
    expect(s.incident('nope')).toBeNull();
    expect(s.incidentByKey(one.key)?.key).toBe(one.key);
    expect(s.incidentByKey('nope')).toBeNull();
    const withEvents = incidents.find((i) => s.eventsOf(i.id).length > 1);
    expect(withEvents).toBeDefined();
    const evs = s.eventsOf(withEvents!.id);
    for (let i = 1; i < evs.length; i++) expect(Date.parse(evs[i]!.at)).toBeGreaterThanOrEqual(Date.parse(evs[i - 1]!.at));
  });

  it('lists events newest first: at descending, Wiener Linien before ÖBB, id descending', () => {
    const s = fakeState({ scenario: 'evening-20261212' });
    const all = golden<FeedEventJson[]>('evening-20261212', 'events.json');
    expect(s.events).toHaveLength(all.length);
    for (let i = 1; i < s.events.length; i++) {
      const a = s.events[i - 1]!;
      const b = s.events[i]!;
      const t = Date.parse(a.at) - Date.parse(b.at);
      expect(t > 0 || (t === 0 && (a.source !== b.source ? a.source === 'wl' : a.id > b.id))).toBe(true);
    }
  });

  it('takes overrides; allFresh follows the two freshness values unless given', () => {
    const s = fakeState({ now: DEFAULT_NOW + 1_800_000, wl: { freshness: 'DELAYED' }, oebb: { freshness: 'OFF' }, lastVisitAt: 5, notice: { kind: 'STALE', sources: ['wl'] } });
    expect(s.now).toBe(DEFAULT_NOW + 1_800_000);
    expect(s.health.wl.freshness).toBe('DELAYED');
    expect(s.health.oebb.freshness).toBe('OFF');
    expect(s.allFresh).toBe(false);
    expect(s.lastVisitAt).toBe(5);
    expect(s.notice).toEqual({ kind: 'STALE', sources: ['wl'] });
    expect(fakeState({ allFresh: false }).allFresh).toBe(false);
    expect(fakeSource('oebb', { why: 'x' }).why).toBe('x');
    expect(fakeSource('wl').freshLimitMs).toBe(1_500_000);
    expect(fakeSource('oebb').freshLimitMs).toBe(150_000);
  });
});

describe('fakeCtx()', () => {
  it('records every call and acts on it', async () => {
    const ctx = fakeCtx({ lang: 'en', ui: { 'now.open.NOW': true } });
    expect(ctx.lang).toBe('en');
    expect(ctx.route).toEqual({ name: 'now' });
    expect(ctx.settings.artStyle).toBe('random');
    ctx.setUi('now.open.NOW', false);
    expect(ctx.ui['now.open.NOW']).toBe(false);
    ctx.setSetting('artStyle', 'lines');
    expect(ctx.settings.artStyle).toBe('lines');
    ctx.navigate({ name: 'more' });
    expect(ctx.route).toEqual({ name: 'more' });
    ctx.refresh();
    expect(await ctx.copy('Text')).toBe(true);
    ctx.toast('kopiert');
    ctx.clearLocalData();
    expect(ctx.calls).toEqual([
      'setUi:"now.open.NOW",false',
      'setSetting:"artStyle","lines"',
      'navigate:{"name":"more"}',
      'refresh:',
      'copy:"Text"',
      'toast:"kopiert"',
      'clearLocalData:',
    ]);
  });

  it('art is stable per slot and nextArt moves on', () => {
    const ctx = fakeCtx({ settings: { artStyle: 'lines' } });
    const a = ctx.art('header', ['logo', 'bim']);
    expect(a).toEqual({ subject: 'logo', style: 'lines' });
    expect(ctx.art('header', ['logo', 'bim'])).toBe(a);
    ctx.nextArt('header', ['logo', 'bim']);
    expect(ctx.art('header', ['logo', 'bim']).subject).toBe('bim');
    expect(fakeCtx().art('allclear', ['allclear'])).toEqual({ subject: 'allclear', style: 'blocks' });
  });
});

describe('fakeDocument()', () => {
  it('has a body, focus and simple selectors', () => {
    const doc = fakeDocument();
    const a = doc.createElement('a');
    a.setAttribute('href', '#/feed');
    a.setAttribute('class', 'x y');
    doc.body.appendChild(a);
    expect(doc.querySelector('body > a.y[href^="#/"]')).toBe(a);
    a.focus();
    expect(doc.activeElement).toBe(a);
    a.remove();
    expect(doc.activeElement).toBe(doc.body);
  });
});
