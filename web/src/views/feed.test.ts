// The feed page (website.md 5.4, 6.1 row D) on the golden events of gap-1657-2123 and evening-20261212: the
// catch-up headers of the snapshot job, the filters, the last-visit divider, the window start and the end links.
import { describe, expect, it } from 'vitest';
import { DATA_HISTORY_URL, findAll, textOf, type VNode } from '../contract';
import { fakeCtx, fakeState } from '../../test/support/golden';
import { fakeDocument } from '../../test/support/fakeDom';
import { render } from '../ui/dom';
import { feedFilterOf, feedView } from './feed';

const cls = (n: VNode): string[] => String(n.attrs.class ?? '').split(' ');
const byClass = (n: VNode, c: string): VNode[] => findAll(n, (x) => cls(x).includes(c));
const rows = (v: VNode): VNode[] => byClass(v, 'feed-row');
const headlines = (v: VNode): string[] => rows(v).map((r) => textOf(byClass(r, 'feed-row__headline')[0]!));
/** The list in reading order: D day, C catch-up header, V visit divider, E row, e row under a catch-up header. */
const shape = (v: VNode): string => {
  const list = byClass(v, 'feed__list')[0];
  if (!list) return '';
  return list.children.map((c) => {
    if (typeof c === 'string') return '?';
    const k = cls(c);
    if (k.includes('feed-day')) return 'D';
    if (k.includes('feed-catchup')) return 'C';
    if (k.includes('feed-visit')) return 'V';
    return k.includes('feed-row--catchup') ? 'e' : 'E';
  }).join('');
};

describe('feed on gap-1657-2123 (a gap in the snapshot job)', () => {
  const state = fakeState({ scenario: 'gap-1657-2123' });

  it('one header per catch-up poll, naming the snapshot job', () => {
    const v = feedView(state, fakeCtx({ now: state.now, route: { name: 'feed', filter: null } }));
    expect(shape(v)).toBe('DCeeeeeCeeeE');
    expect(byClass(v, 'feed-day').map((d) => textOf(d))).toEqual(['Heute']);
    expect(byClass(v, 'feed-catchup').map((d) => textOf(d))).toEqual([
      'Lücke im Snapshot-Job, 16:57 bis 21:23',
      'Lücke im Snapshot-Job, 16:57 bis 21:23',
    ]);
    // Catch-up rows carry no exact time; they say between which polls it happened.
    const catchUp = rows(v).filter((r) => cls(r).includes('feed-row--catchup'));
    expect(catchUp.every((r) => textOf(byClass(r, 'feed-row__time')[0]!) === '')).toBe(true);
    expect(textOf(byClass(catchUp[0]!, 'feed-row__detail')[0]!)).toBe('beendet zwischen 16:57 und 21:23');
    // The four lifts of the second poll are one quiet row; the window starts with the Wiener Linien first check.
    expect(headlines(v)).toEqual([
      '1: Verkehrsunfall', '31: Falschparker', 'O: Verkehrsüberlastung', '60: Rettungseinsatz', '12: Verkehrsunfall',
      '4 Aufzüge', '60: Rettungseinsatz', 'U2: Schadhaftes Fahrzeug',
      'Beginn der Wiener-Linien-Aufzeichnung: 51 Meldungen',
    ]);
    const lifts = rows(v)[5]!;
    expect(cls(lifts)).toContain('feed-row--quiet');
    expect(lifts.tag).toBe('div');
    expect(textOf(byClass(lifts, 'feed-row__detail')[0]!)).toBe('zwischen 16:57 und 21:23');
    const baseline = rows(v)[8]!;
    expect(textOf(byClass(baseline, 'feed-row__time')[0]!)).toBe('16:57');
    expect(byClass(baseline, 'feed-row__headline')[0]!.attrs.lang).toBeUndefined();
  });

  it('English', () => {
    const v = feedView(state, fakeCtx({ now: state.now, lang: 'en' }));
    expect(byClass(v, 'feed-catchup').map((d) => textOf(d))[0]).toBe('Gap in the snapshot job, 16:57 to 21:23');
    expect(textOf(findAll(v, (n) => n.tag === 'h1')[0]!)).toBe('Feed');
    expect(headlines(v).at(-1)).toBe('Start of the Wiener Linien record: 51 entries');
  });

  it('a row of one incident opens its detail; source titles are marked German', () => {
    const v = feedView(state, fakeCtx({ now: state.now }));
    const first = rows(v)[0]!;
    expect(first.tag).toBe('a');
    expect(String(first.attrs.href)).toMatch(/^#\/i\/wl%3Alang%3A/);
    expect(byClass(first, 'feed-row__headline')[0]!.attrs.lang).toBe('de');
    expect(textOf(byClass(first, 'type-chip')[0]!)).toBe('BEENDET');
    expect(textOf(byClass(first, 'badge')[0]!)).toBe('1');
  });
});

describe('filters', () => {
  const state = fakeState({ scenario: 'gap-1657-2123' });

  it('four chips with the app words; the stored filter is selected; a tap stores the choice', () => {
    const ctx = fakeCtx({ now: state.now, settings: { feedFilter: 'PLANNED' } });
    const v = feedView(state, ctx);
    const chips = byClass(v, 'chip');
    expect(chips.map((c) => textOf(c))).toEqual(['Alle', 'Störungen', 'Geplant', 'Aufzüge']);
    expect(chips.map((c) => c.attrs['aria-pressed'])).toEqual([false, false, true, false]);
    expect(headlines(v)).toEqual(['1A: Einkaufssamstag', '2A: Einkaufssamstag', '3A: Einkaufssamstag', '13A: Einkaufssamstag'].reverse());
    (chips[3]!.attrs.onclick as () => void)();
    expect(ctx.calls).toContain('setSetting:"feedFilter","FACILITIES"');
    expect(ctx.calls.some((c) => c.startsWith('navigate:'))).toBe(false);
    expect(byClass(feedView(state, fakeCtx({ lang: 'en' })), 'chip').map((c) => textOf(c))).toEqual(['All', 'Disruptions', 'Planned', 'Lifts']);
  });

  it('Aufzüge shows lifts and escalators, folded per poll and event type, as the app does', () => {
    const v = feedView(state, fakeCtx({ now: state.now, settings: { feedFilter: 'FACILITIES' } }));
    expect(headlines(v)).toEqual(['2 Rolltreppen', '12 Aufzüge und Rolltreppen']);
    expect(rows(v).every((r) => cls(r).includes('feed-row--quiet'))).toBe(true);
  });

  it('Störungen shows the unplanned only', () => {
    const v = feedView(state, fakeCtx({ now: state.now, settings: { feedFilter: 'DISRUPTIONS' } }));
    expect(headlines(v)).toEqual([
      '1: Verkehrsunfall', '31: Falschparker', 'O: Verkehrsüberlastung', '60: Rettungseinsatz', '12: Verkehrsunfall',
      '60: Rettungseinsatz', 'U2: Schadhaftes Fahrzeug',
    ]);
  });

  it('a route with a filter wins over the stored one, and a chip keeps the address true', () => {
    const ctx = fakeCtx({ now: state.now, route: { name: 'feed', filter: 'DISRUPTIONS' }, settings: { feedFilter: 'ALL' } });
    expect(feedFilterOf(ctx)).toBe('DISRUPTIONS');
    const v = feedView(state, ctx);
    expect(byClass(v, 'chip').map((c) => c.attrs['aria-pressed'])).toEqual([false, true, false, false]);
    (byClass(v, 'chip')[0]!.attrs.onclick as () => void)();
    expect(ctx.calls).toEqual(expect.arrayContaining(['setSetting:"feedFilter","ALL"', 'navigate:{"name":"feed","filter":"ALL"}']));
  });
});

describe('feed on evening-20261212', () => {
  it('the divider at the last visit, the source rows and the window start', () => {
    const state = fakeState({ scenario: 'evening-20261212', lastVisitAt: Date.parse('2026-12-12T21:50:00+01:00') });
    const v = feedView(state, fakeCtx({ now: state.now }));
    expect(shape(v)).toBe('DEEEVEEEEE');
    expect(textOf(byClass(v, 'feed-visit')[0]!)).toBe('seit deinem letzten Besuch (Sa 21:50)');
    expect(headlines(v)).toEqual([
      '60: Rettungseinsatz', '95A: Verspätungen', '60: Rettungseinsatz', 'Aufzug außer Betrieb: Tscherttegasse', 'Aufzug außer Betrieb: Volkstheater',
      'Beginn der Wiener-Linien-Aufzeichnung: 54 Meldungen', 'Wiener Linien antwortet wieder.', 'Wiener Linien antwortet nicht mehr.',
    ]);
    const updated = rows(v)[2]!;
    expect(textOf(byClass(updated, 'type-chip')[0]!)).toBe('GEÄNDERT');
    expect(textOf(byClass(updated, 'feed-row__detail')[0]!)).toBe('Geändert: erwartetes Ende');
    expect(textOf(byClass(updated, 'feed-row__time')[0]!)).toBe('21:53');
    const ended = rows(v)[0]!;
    expect(textOf(byClass(ended, 'feed-row__evidence')[0]!).length).toBeGreaterThan(0);
    // Quiet lift rows carry no severity mark and no evidence line.
    const lift = rows(v)[3]!;
    expect(cls(lift)).toContain('feed-row--quiet');
    expect(byClass(lift, 'sev')).toHaveLength(0);
    expect(byClass(lift, 'feed-row__evidence')).toHaveLength(0);
  });

  it('only an unchanged source title is marked German; a lift row in our own words follows the page language', () => {
    const state = fakeState({ scenario: 'evening-20261212' });
    const v = feedView(state, fakeCtx({ now: state.now, lang: 'en' }));
    const headlineOf = (text: string): VNode => byClass(v, 'feed-row__headline').find((n) => textOf(n) === text)!;
    expect(headlineOf('Lift out of service: Tscherttegasse').attrs.lang).toBeUndefined();
    expect(headlineOf('95A: Verspätungen').attrs.lang).toBe('de');
  });

  it('no divider on a first visit', () => {
    const v = feedView(fakeState({ scenario: 'evening-20261212' }), fakeCtx());
    expect(byClass(v, 'feed-visit')).toHaveLength(0);
  });
});

describe('the end of the feed', () => {
  it('the link to the older history and the attribution', () => {
    const v = feedView(fakeState(), fakeCtx());
    const older = findAll(v, (n) => n.tag === 'a' && n.attrs.href === DATA_HISTORY_URL)[0]!;
    expect(textOf(older)).toBe('Ältere Einträge: Verlauf des data-Zweigs (öffnet eine andere Website)');
    expect(older.attrs.target).toBe('_blank');
    expect(older.attrs.rel).toBe('noopener noreferrer');
    const foot = findAll(v, (n) => n.tag === 'footer')[0]!;
    expect(textOf(foot)).toBe('Datenquelle: Stadt Wien – data.wien.gv.atÖBB-Meldungen: Quelle ÖBB');
  });

  it('an empty feed says so', () => {
    const state = { ...fakeState(), events: [] };
    expect(textOf(byClass(feedView(state, fakeCtx()), 'feed__empty')[0]!)).toBe('Noch keine Einträge.');
  });

  it('renders into a document with one h1 and only safe links', () => {
    const doc = fakeDocument();
    const root = doc.createElement('div');
    doc.body.appendChild(root);
    const state = fakeState({ scenario: 'gap-1657-2123' });
    render(root, feedView(state, fakeCtx({ now: state.now })));
    expect(root.querySelectorAll('h1')).toHaveLength(1);
    const hrefs = Array.from(root.querySelectorAll('a')).map((a) => a.getAttribute('href') ?? '');
    expect(hrefs.every((x) => x.startsWith('#/') || x === DATA_HISTORY_URL)).toBe(true);
    expect(root.querySelectorAll('time').length).toBe(1);
  });
});
