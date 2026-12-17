// Aktuell (website.md 5.3, 6.1 row D) on the golden boards of pc-1657 and evening-20261212: sections and row counts
// as board.json, the fold row, the station groups, the hidden count, the honest notice (the all-clear art only for
// ALL_CLEAR with both sources FRESH), the line filter, refresh waits and the attribution.
import { describe, expect, it } from 'vitest';
import { findAll, textOf, type BoardJson, type VNode } from '../contract';
import { DEFAULT_NOW, fakeCtx, fakeState, golden } from '../../test/support/golden';
import { fakeDocument } from '../../test/support/fakeDom';
import { UI_STOP_LABELS, loadStopLabels } from '../ui/stopLabels';
import { render } from '../ui/dom';
import { UI_OFFLINE, UI_REFRESH } from '../ui/shell';
import { UI_FOLD, UI_LINE, UI_OPEN, UI_STATION, nowView, shownNotice } from './now';

const MIN = 60_000;
const cls = (n: VNode): string[] => String(n.attrs.class ?? '').split(' ');
const byClass = (n: VNode, c: string): VNode[] => findAll(n, (x) => cls(x).includes(c));
const sectionOf = (v: VNode, id: string): VNode => findAll(v, (n) => n.attrs.key === `sec-${id}`)[0]!;
const rowsOf = (sec: VNode): VNode[] => findAll(sec, (n) => String(n.attrs.key ?? '').startsWith('row-'));
const stationsOf = (sec: VNode): VNode[] => findAll(sec, (n) => String(n.attrs.key ?? '').startsWith('st-'));
const art = (v: VNode): VNode[] => findAll(v, (n) => cls(n).includes('art'));
const click = (n: VNode): void => (n.attrs.onclick as () => void)();
const allOpen = { [UI_OPEN('FACILITIES')]: true, [UI_OPEN('LONG_RUNNING')]: true };

describe('Aktuell on pc-1657', () => {
  const board = golden<BoardJson>('pc-1657', 'board.json');
  const state = fakeState();

  it('shows the four sections with the counts and rows of board.json', () => {
    const v = nowView(state, fakeCtx({ ui: allOpen }));
    const ids = findAll(v, (n) => String(n.attrs.key ?? '').startsWith('sec-')).map((n) => n.attrs.key);
    expect(ids).toEqual(['sec-NOW', 'sec-PLANNED', 'sec-FACILITIES', 'sec-LONG_RUNNING']);
    for (const s of board.sections) {
      const sec = sectionOf(v, s.id);
      expect(textOf(byClass(sec, 'section-header__count')[0]!)).toBe(String(s.incidentCount));
      expect(rowsOf(sec).map((r) => textOf(byClass(r, 'row__title')[0]!))).toEqual(s.rows.map((r) => r.title));
      expect(stationsOf(sec)).toHaveLength(s.stations.length);
    }
    expect(textOf(byClass(sectionOf(v, 'NOW'), 'section-header__title')[0]!)).toBe('Störungen');
    expect(rowsOf(sectionOf(v, 'NOW'))).toHaveLength(7);
    expect(rowsOf(sectionOf(v, 'PLANNED'))).toHaveLength(5);
    expect(stationsOf(sectionOf(v, 'FACILITIES'))).toHaveLength(23);
    expect(rowsOf(sectionOf(v, 'LONG_RUNNING'))).toHaveLength(3);
  });

  it('folds lifts and long-running works by default; a tap on a header asks to toggle it', () => {
    const ctx = fakeCtx();
    const v = nowView(state, ctx);
    expect(stationsOf(sectionOf(v, 'FACILITIES'))).toHaveLength(0);
    expect(rowsOf(sectionOf(v, 'LONG_RUNNING'))).toHaveLength(0);
    const buttons = findAll(v, (n) => cls(n).includes('section-header__button'));
    expect(buttons.map((b) => b.attrs['aria-expanded'])).toEqual([true, true, false, false]);
    click(buttons[0]!);
    click(buttons[2]!);
    expect(ctx.calls).toContain('setUi:"now.open.NOW",false');
    expect(ctx.calls).toContain('setUi:"now.open.FACILITIES",true');
    expect(rowsOf(sectionOf(nowView(state, ctx), 'NOW'))).toHaveLength(0);
  });

  it('a row: badges, German headline, since, until and stops, effect and operator; a single row opens the detail', () => {
    const v = nowView(state, fakeCtx());
    const row31 = rowsOf(sectionOf(v, 'NOW'))[1]!;
    expect(row31.tag).toBe('a');
    expect(row31.attrs.href).toBe('#/i/wl%3Alang%3AI20261212-0029%4020261212T155738Z');
    expect(cls(row31)).toContain('card--warning');
    const title = byClass(row31, 'row__title')[0]!;
    expect(textOf(title)).toBe('31: Falschparker');
    expect(title.attrs.lang).toBe('de');
    expect(textOf(byClass(row31, 'row__meta')[0]!)).toBe('seit 16:15 · bis ca. 17:09 · 7 Haltestellen');
    expect(textOf(byClass(row31, 'row__effect')[0]!)).toMatch(/ · Wiener Linien$/);
    expect(textOf(byClass(row31, 'badge')[0]!)).toBe('31');
    expect(byClass(row31, 'sev--warning')).toHaveLength(1);
    // A row without a line shows the operator chip.
    const noStop = rowsOf(sectionOf(v, 'NOW'))[3]!;
    expect(textOf(byClass(noStop, 'row__title')[0]!)).toBe('Kein Halt');
    expect(textOf(byClass(noStop, 'badge')[0]!)).toBe('WLWiener Linien');
    const en = rowsOf(sectionOf(nowView(state, fakeCtx({ lang: 'en' })), 'NOW'))[1]!;
    expect(textOf(byClass(en, 'row__meta')[0]!)).toBe('since 16:15 · until about 17:09 · 7 stops');
    expect(textOf(byClass(en, 'row__title')[0]!)).toBe('31: Falschparker');
  });

  it('a row names its stops once the names are loaded, instead of their number', async () => {
    const v = nowView(state, fakeCtx({ ui: { [UI_STOP_LABELS]: await loadStopLabels() } }));
    const [row31, noStop] = [1, 3].map((k) => rowsOf(sectionOf(v, 'NOW'))[k]!);
    expect(textOf(byClass(row31!, 'row__meta')[0]!)).toBe('seit 16:15 · bis ca. 17:09');
    expect(textOf(byClass(row31!, 'row__stops')[0]!)).toMatch(/^[^·]+ · [^·]+ · [^·]+ · \+3$/);
    expect(textOf(byClass(noStop!, 'row__stops')[0]!)).toBe('Rathausplatz, Burgtheater');
    // Three lines in one row: the stops of all of them.
    expect(textOf(byClass(rowsOf(sectionOf(v, 'PLANNED'))[0]!, 'row__stops')[0]!)).toMatch(/ · \+[0-9]+$/);
  });

  it('the fold row "1A, 2A, 3A" unfolds into its three incidents', () => {
    const fold = board.sections[1]!.rows[0]!;
    const ctx = fakeCtx();
    const row = rowsOf(sectionOf(nowView(state, ctx), 'PLANNED'))[0]!;
    expect(row.tag).toBe('div');
    expect(textOf(byClass(row, 'row__title')[0]!)).toBe('1A, 2A, 3A: Einkaufssamstag');
    expect(textOf(byClass(row, 'badges')[0]!)).toBe('1A2A3A');
    const button = byClass(row, 'row__fold')[0]!;
    expect(textOf(button)).toBe('Gleiche Meldung auf 3 Linien: einzeln zeigen');
    expect(button.attrs['aria-expanded']).toBe(false);
    click(button);
    expect(ctx.calls).toContain(`setUi:${JSON.stringify(UI_FOLD(fold.rowId))},true`);
    const open = rowsOf(sectionOf(nowView(state, ctx), 'PLANNED'))[0]!;
    expect(textOf(byClass(open, 'row__fold')[0]!)).toBe('Gleiche Meldung auf 3 Linien: ausblenden');
    const members = byClass(open, 'member');
    expect(members.map((m) => m.attrs.href)).toEqual(fold.incidentIds.map((id) => `#/i/${encodeURIComponent(id)}`));
    expect(textOf(members[0]!)).toContain('3A: Einkaufssamstag');
  });

  it('lifts and escalators by station; a station unfolds into its devices', () => {
    const ctx = fakeCtx({ ui: allOpen });
    const sec = sectionOf(nowView(state, ctx), 'FACILITIES');
    const names = stationsOf(sec).map((s) => textOf(byClass(s, 'station__name')[0]!));
    expect(names).toEqual(board.sections[2]!.stations.map((g) => g.station));
    const klieber = stationsOf(sec).find((s) => textOf(byClass(s, 'station__name')[0]!) === 'Kliebergasse')!;
    expect(textOf(byClass(klieber, 'station__counts')[0]!)).toBe('2 Aufzüge · Wiener Linien');
    expect(byClass(klieber, 'device')).toHaveLength(0);
    click(byClass(klieber, 'station__head')[0]!);
    expect(ctx.calls).toContain(`setUi:${JSON.stringify(UI_STATION('WL-Kliebergasse'))},true`);
    const opened = stationsOf(sectionOf(nowView(state, ctx), 'FACILITIES')).find((s) => textOf(byClass(s, 'station__name')[0]!) === 'Kliebergasse')!;
    const devices = byClass(opened, 'device');
    expect(devices).toHaveLength(2);
    expect(devices.every((d) => String(d.attrs.href).startsWith('#/i/wl%3Alift%3A'))).toBe(true);
    expect(textOf(byClass(devices[0]!, 'device__head')[0]!)).toMatch(/^Aufzug/);
  });

  it('the affected lines in the app order; a chip filters the rows, a second tap clears', () => {
    const ctx = fakeCtx();
    const v = nowView(state, ctx);
    const chips = byClass(v, 'line-chip');
    expect(chips.map((c) => textOf(byClass(c, 'badge')[0]!))).toEqual(['1', '1A', '2A', '3A', '12', '13A', '31', '60', '66A', '71', '74A', '80A', 'O']);
    expect(chips.every((c) => c.attrs['aria-pressed'] === false)).toBe(true);
    expect(textOf(byClass(v, 'lines__title')[0]!)).toBe('Betroffene Linien');
    click(chips[6]!);
    expect(ctx.calls).toContain('setUi:"now.line","31"');
    const filtered = nowView(state, ctx);
    expect(byClass(filtered, 'line-chip')[6]!.attrs['aria-pressed']).toBe(true);
    expect(rowsOf(sectionOf(filtered, 'NOW')).map((r) => textOf(byClass(r, 'row__title')[0]!))).toEqual(['31: Falschparker']);
    expect(textOf(byClass(sectionOf(filtered, 'NOW'), 'section-header__count')[0]!)).toBe('1');
    expect(rowsOf(sectionOf(filtered, 'PLANNED'))).toHaveLength(0);
    expect(textOf(byClass(sectionOf(filtered, 'PLANNED'), 'board-section__empty')[0]!)).toBe('Keine Einträge');
    expect(textOf(byClass(filtered, 'lines__filter')[0]!)).toBe('Nur Linie 31 · alle zeigen');
    click(byClass(filtered, 'line-chip')[6]!);
    expect(ctx.calls.at(-1)).toBe('setUi:"now.line",null');
    expect(rowsOf(sectionOf(nowView(state, ctx), 'NOW'))).toHaveLength(7);
  });

  it('a line filter for a line without a chip is ignored', () => {
    const v = nowView(state, fakeCtx({ ui: { [UI_LINE]: 'U6' } }));
    expect(rowsOf(sectionOf(v, 'NOW'))).toHaveLength(7);
    expect(byClass(v, 'lines__filter')).toHaveLength(0);
  });

  it('the health strip: both sources with their state and time, Wiener Linien via GitHub; it opens Mehr', () => {
    const later = fakeState({ now: DEFAULT_NOW + 7 * MIN });
    const v = nowView(later, fakeCtx({ now: later.now }));
    const strip = byClass(v, 'health')[0]!;
    expect(strip.tag).toBe('a');
    expect(strip.attrs.href).toBe('#/more');
    const rows = byClass(strip, 'health__row').map((r) => textOf(r));
    expect(rows[0]).toBe('Wiener LinienStand 16:57 · vor 7 min · über GitHub');
    expect(rows[1]).toMatch(/^ÖBBaktuell · \d\d:\d\d:\d\d$/);
    const bad = nowView(fakeState({ oebb: { freshness: 'REFUSED', why: 'err_AUTH' } }), fakeCtx());
    expect(textOf(byClass(bad, 'health__row')[1]!)).toContain('abgelehnt (err_AUTH)');
    expect(cls(byClass(bad, 'health__line')[1]!)).toContain('health__line--bad');
  });

  it('the header art: one piece, stable per slot, a tap shows another', () => {
    const ctx = fakeCtx();
    const v = nowView(state, ctx);
    const header = art(v);
    expect(header).toHaveLength(1);
    expect(header[0]!.tag).toBe('button');
    expect(ctx.calls[0]).toBe('art:"header",["logo","bim","ubahn","sbahn","badner"]');
    click(header[0]!);
    expect(ctx.calls).toContain('nextArt:"header",["logo","bim","ubahn","sbahn","badner"]');
  });

  it('the attribution: Wiener Linien never translated, ÖBB named', () => {
    for (const lang of ['de', 'en'] as const) {
      const foot = findAll(nowView(state, fakeCtx({ lang })), (n) => n.tag === 'footer')[0]!;
      expect(textOf(foot.children[0]!)).toBe('Datenquelle: Stadt Wien – data.wien.gv.at');
      expect(textOf(foot.children[1]!)).toBe(lang === 'de' ? 'ÖBB-Meldungen: Quelle ÖBB' : 'ÖBB messages: source ÖBB');
    }
  });

  it('one h1 per page, focusable for the route change', () => {
    const h1 = findAll(nowView(state, fakeCtx()), (n) => n.tag === 'h1');
    expect(h1).toHaveLength(1);
    expect(h1[0]!.attrs.tabindex).toBe('-1');
    expect(textOf(h1[0]!)).toBe('Aktuell');
  });
});

describe('the notice: never all clear without fresh data', () => {
  const empty = (): BoardJson => {
    const b = golden<BoardJson>('pc-1657', 'board.json');
    return { ...b, sections: b.sections.map((s) => (s.id === 'NOW' ? { ...s, incidentCount: 0, rows: [] } : s)), lineStatus: [] };
  };
  const withBoard = (o: Parameters<typeof fakeState>[0]) => ({ ...fakeState(o), board: empty() });

  it('ALL_CLEAR with both sources FRESH: the all-clear art and both times', () => {
    const state = withBoard({ notice: { kind: 'ALL_CLEAR' }, now: DEFAULT_NOW + 12 * MIN });
    const v = nowView(state, fakeCtx({ now: state.now }));
    expect(art(v)).toHaveLength(2);
    const clear = byClass(v, 'allclear')[0]!;
    expect(textOf(byClass(clear, 'allclear__title')[0]!)).toBe('Keine Störungen gemeldet');
    expect(textOf(byClass(clear, 'allclear__times')[0]!)).toMatch(/^Wiener Linien Stand 16:57 \(vor 12 min\) · ÖBB \d\d:\d\d:\d\d$/);
    expect(art(clear)[0]!.attrs['aria-label']).toBe('Zeichnung: Wien bei Nacht mit Straßenbahn, alles ruhig');
  });

  it('never with Wiener Linien DELAYED or ÖBB OFF, whatever the notice says', () => {
    for (const over of [{ wl: { freshness: 'DELAYED' as const } }, { oebb: { freshness: 'OFF' as const } }, { allFresh: false }]) {
      const state = withBoard({ notice: { kind: 'ALL_CLEAR' }, ...over });
      const v = nowView(state, fakeCtx());
      expect(art(v)).toHaveLength(1); // the header only
      expect(byClass(v, 'allclear')).toHaveLength(0);
      expect(byClass(v, 'notice--nodata')).toHaveLength(1);
    }
    expect(shownNotice(withBoard({ notice: { kind: 'ALL_CLEAR' }, oebb: { freshness: 'OFF' } }))).toEqual({ kind: 'NO_CURRENT_DATA', sources: ['oebb'] });
  });

  it('never offline (website.md 2.3), even while both sources are still FRESH', () => {
    const state = withBoard({ notice: { kind: 'ALL_CLEAR' } });
    expect(byClass(nowView(state, fakeCtx()), 'allclear')).toHaveLength(1);
    const offline = nowView(state, fakeCtx({ ui: { [UI_OFFLINE]: true } }));
    expect(byClass(offline, 'allclear')).toHaveLength(0);
    expect(art(offline)).toHaveLength(1);
    expect(textOf(byClass(offline, 'notice__title')[0]!)).toBe(' Keine aktuellen Daten von Wiener Linien und ÖBB – keine Entwarnung möglich');
    const cached = withBoard({ notice: { kind: 'ALL_CLEAR' } });
    const fromCache = { ...cached, health: { ...cached.health, wl: { ...cached.health.wl, snapshot: { ...cached.health.wl.snapshot!, fromCache: true } } } };
    expect(byClass(nowView(fromCache, fakeCtx()), 'allclear')).toHaveLength(0);
  });

  it('NO_CURRENT_DATA names the source, says no all-clear is possible, without art', () => {
    const state = withBoard({ notice: { kind: 'NO_CURRENT_DATA', sources: ['oebb'] }, oebb: { freshness: 'STALE' } });
    const v = nowView(state, fakeCtx());
    expect(art(v)).toHaveLength(1);
    expect(textOf(byClass(v, 'notice__title')[0]!)).toBe(' Keine aktuellen Daten von ÖBB – keine Entwarnung möglich');
    expect(textOf(byClass(v, 'notice__text')[0]!)).toBe('Ob gerade etwas gestört ist, ist nicht bekannt.');
    const both = nowView(withBoard({ notice: { kind: 'NO_CURRENT_DATA', sources: ['wl', 'oebb'] } }), fakeCtx({ lang: 'en' }));
    expect(textOf(byClass(both, 'notice__title')[0]!)).toBe(' No current data from Wiener Linien and ÖBB – no all-clear possible');
  });

  it('STALE: a banner over the list naming the sources', () => {
    const v = nowView(fakeState({ notice: { kind: 'STALE', sources: ['wl'] }, wl: { freshness: 'STALE' } }), fakeCtx());
    expect(textOf(byClass(v, 'notice--stale')[0]!)).toBe('Keine aktuellen Daten von Wiener Linien: Diese Liste kann veraltet sein.');
    expect(rowsOf(sectionOf(v, 'NOW'))).toHaveLength(7);
  });

  it('before any data: "Noch keine Daten" without art or sections', () => {
    const state = fakeState({
      wl: { freshness: 'NO_DATA_YET', state: null, lastOkAt: null, lastAttemptAt: null, snapshot: null },
      oebb: { freshness: 'NO_DATA_YET', state: null, lastOkAt: null, lastAttemptAt: null },
      notice: { kind: 'NO_CURRENT_DATA', sources: ['wl', 'oebb'] },
    });
    const v = nowView(state, fakeCtx());
    expect(textOf(byClass(v, 'now__nodata')[0]!)).toBe('Noch keine Daten');
    expect(art(v)).toHaveLength(1);
    expect(findAll(v, (n) => String(n.attrs.key ?? '').startsWith('sec-'))).toHaveLength(0);
    expect(textOf(byClass(v, 'health__row')[0]!)).toBe('Wiener LinienSnapshot wird geladen … · über GitHub');
    expect(textOf(byClass(v, 'health__row')[1]!)).toBe('ÖBBnoch keine Daten');
  });
});

describe('Aktuell on evening-20261212 and the ÖBB scenarios', () => {
  it('evening: four disruptions, three planned, 27 stations', () => {
    const board = golden<BoardJson>('evening-20261212', 'board.json');
    const v = nowView(fakeState({ scenario: 'evening-20261212' }), fakeCtx({ ui: allOpen }));
    expect(rowsOf(sectionOf(v, 'NOW')).map((r) => textOf(byClass(r, 'row__title')[0]!))).toEqual(board.sections[0]!.rows.map((r) => r.title));
    expect(rowsOf(sectionOf(v, 'NOW'))).toHaveLength(4);
    expect(rowsOf(sectionOf(v, 'PLANNED'))).toHaveLength(3);
    expect(stationsOf(sectionOf(v, 'FACILITIES'))).toHaveLength(27);
    expect(byClass(v, 'now__hidden')).toHaveLength(0);
  });

  it('since the last visit: the MAIN events after it, leading to the feed', () => {
    const state = fakeState({ scenario: 'evening-20261212', lastVisitAt: Date.parse('2026-12-12T21:50:00+01:00') });
    const v = nowView(state, fakeCtx());
    const line = byClass(v, 'since-visit')[0]!;
    expect(line.attrs.href).toBe('#/feed');
    expect(textOf(line)).toBe('Seit deinem letzten Besuch (Sa 21:50): 1 neu, 1 geändert, 1 beendet');
    expect(textOf(byClass(nowView(state, fakeCtx({ lang: 'en' })), 'since-visit')[0]!)).toBe('Since your last visit (Sat 21:50): 1 new, 1 changed, 1 ended');
    // Nothing for a first visit, or when nothing for the main audience happened since.
    expect(byClass(nowView(fakeState({ scenario: 'evening-20261212' }), fakeCtx()), 'since-visit')).toHaveLength(0);
    expect(byClass(nowView(fakeState({ scenario: 'evening-20261212', lastVisitAt: Date.parse('2026-12-12T22:12:00+01:00') }), fakeCtx()), 'since-visit')).toHaveLength(0);
  });

  it('ÖBB: the hidden count, "berührt Wien", and stations named from this browser', () => {
    const board = golden<BoardJson>('him-catalog', 'board.json');
    const touches = board.sections.flatMap((s) => s.rows).filter((r) => r.scope === 'TOUCHES').length;
    expect(touches).toBeGreaterThan(0);
    const ids = board.sections[2]!.stations.map((g) => g.station);
    const stations = { [ids[0]!]: { name: 'Zweite Teststation', lat: 48.2, lon: 16.37 }, [ids[1]!]: { name: 'Erste Teststation', lat: null, lon: null } };
    const v = nowView(fakeState({ scenario: 'him-catalog', stations }), fakeCtx({ ui: allOpen }));
    expect(textOf(byClass(v, 'now__hidden')[0]!)).toBe('1 weitere ÖBB-Meldung außerhalb Wiens');
    expect(findAll(v, (n) => n.tag === 'span' && textOf(n) === 'berührt Wien' && cls(n).includes('tag'))).toHaveLength(touches);
    const sec = sectionOf(v, 'FACILITIES');
    expect(stationsOf(sec).map((s) => textOf(byClass(s, 'station__name')[0]!))).toEqual(['Erste Teststation', 'Zweite Teststation']);
    expect(textOf(byClass(stationsOf(sec)[0]!, 'station__counts')[0]!)).toMatch(/ · ÖBB$/);
    // Without names the group is called by the station id.
    const plain = sectionOf(nowView(fakeState({ scenario: 'him-catalog' }), fakeCtx({ ui: allOpen })), 'FACILITIES');
    expect(stationsOf(plain).map((s) => textOf(byClass(s, 'station__name')[0]!))).toEqual(ids);
  });
});

describe('refresh', () => {
  it('the button asks the radar; the waits of the gates are said', () => {
    const state = fakeState();
    const ctx = fakeCtx({ ui: { [UI_REFRESH]: { running: false, waits: [{ source: 'oebb', until: state.now + 30_000 }, { source: 'wl', until: state.now - 1 }] } } });
    const v = nowView(state, ctx);
    const button = byClass(v, 'refresh__button')[0]!;
    expect(textOf(button)).toBe('Aktualisieren');
    click(button);
    expect(ctx.calls).toContain('refresh:');
    expect(byClass(v, 'refresh__note').map((n) => textOf(n))).toEqual(['ÖBB: nächste Anfrage um 16:58:08']);
    const running = nowView(state, fakeCtx({ ui: { [UI_REFRESH]: { running: true, waits: [] } } }));
    expect(byClass(running, 'refresh__button')[0]!.attrs.disabled).toBe(true);
    expect(textOf(byClass(running, 'refresh__note')[0]!)).toBe('Frage die Quellen ab, so schnell es die Anfragegrenzen erlauben …');
  });
});

describe('rendered', () => {
  it('renders into a document; source texts are marked German; every link is kept', () => {
    const doc = fakeDocument();
    const root = doc.createElement('div');
    doc.body.appendChild(root);
    render(root, nowView(fakeState(), fakeCtx({ lang: 'en', ui: allOpen })));
    const titles = Array.from(root.querySelectorAll('.row__title'));
    expect(titles.length).toBe(15);
    expect(titles.every((t) => t.getAttribute('lang') === 'de')).toBe(true);
    const links = Array.from(root.querySelectorAll('a'));
    expect(links.every((a) => (a.getAttribute('href') ?? '').startsWith('#/'))).toBe(true);
    expect(root.querySelectorAll('h1')).toHaveLength(1);
  });
});
