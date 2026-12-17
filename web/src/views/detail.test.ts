// The detail view (website.md 5.5, 6.1 row E): the line-31 incident of pc-1657 with its original text in
// lang="de", an ÖBB incident with its markup stripped and its text never parsed, the fallback by key, the gone
// page, and every tracked incident drawn in both languages.
import { describe, expect, it } from 'vitest';
import { findAll, hrefOf, textOf, type IncidentJson, type RadarState, type VNode } from '../contract';
import { golden, fakeCtx, fakeState, trackedScenarios } from '../../test/support/golden';
import { fakeDocument } from '../../test/support/fakeDom';
import { render } from '../ui/dom';
import { UI_STOP_LABELS, loadStopLabels } from '../ui/stopLabels';
import { detailView, keyOfId } from './detail';
import { DRAFT_KEY, isDraft } from '../report/compose';

const LINE31 = 'wl:lang:I20261212-0029@20261212T155738Z';
const byClass = (tree: VNode, cls: string): VNode[] =>
  findAll(tree, (n) => typeof n.attrs.class === 'string' && n.attrs.class.split(' ').includes(cls));
const one = (tree: VNode, cls: string): VNode => {
  const found = byClass(tree, cls);
  expect(found.length, cls).toBeGreaterThan(0);
  return found[0]!;
};
const hrefs = (tree: VNode): string[] => findAll(tree, (n) => typeof n.attrs.href === 'string').map((n) => n.attrs.href as string);
const kvRows = (tree: VNode): [string, string][] =>
  byClass(tree, 'kv__row').map((r) => [textOf(one(r, 'kv__label')), textOf(one(r, 'kv__value'))]);

function view(state: RadarState, id: string, lang: 'de' | 'en' = 'de') {
  const ctx = fakeCtx({ route: { name: 'incident', id }, lang, now: state.now });
  return { tree: detailView(state, ctx), ctx };
}

/** A state whose incident lookup also knows [extra]. */
function withIncident(state: RadarState, extra: IncidentJson): RadarState {
  return { ...state, incident: (id: string) => (id === extra.id ? extra : state.incident(id)) };
}

describe('a Wiener Linien line (line 31, pc-1657)', () => {
  const state = fakeState();
  const { tree, ctx } = view(state, LINE31);

  it('identity: badge, the German title as the one h1, chips, effect and operator', () => {
    const h1 = findAll(tree, (n) => n.tag === 'h1');
    expect(h1).toHaveLength(1);
    expect(textOf(h1[0])).toBe('31: Falschparker');
    expect(h1[0]!.attrs.lang).toBe('de');
    expect(textOf(one(tree, 'badges'))).toBe('31');
    expect(textOf(one(tree, 'detail__chips'))).toBe('WarnungWarnungAktivStörung');
    expect(textOf(one(tree, 'detail__effect'))).toBe('Betrieb nur auf Teilstrecke · Wiener Linien');
  });

  it('the vehicle that fits, stable per incident, tap for another', () => {
    expect(ctx.calls).toContain(`art:"detail:${LINE31}",["bim"]`);
    const art = findAll(tree, (n) => n.tag === 'button' && n.attrs.class === 'art art--tap');
    expect(art).toHaveLength(1);
    (art[0]!.attrs.onclick as () => void)();
    expect(ctx.calls).toContain(`nextArt:"detail:${LINE31}",["bim"]`);
  });

  it('the original text in German, as delivered, with the note', () => {
    const quote = one(tree, 'quote');
    expect(quote.attrs.lang).toBe('de');
    // The title equals the incident's title, so only the body is shown, as the app does.
    expect(textOf(quote)).toBe('Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.');
    expect(textOf(one(one(tree, 'detail__text'), 'panel__note'))).toBe('So von der Quelle veröffentlicht, auf Deutsch.');
  });

  it('facts: expected end, cause, stops as a count plus ids', () => {
    const facts = one(tree, 'detail__facts');
    expect(kvRows(facts)).toEqual([
      ['Erwartetes Ende', 'bis ca. 17:09'],
      ['Ursache', 'Sonstiges'],
      ['Betroffen', '7 Haltestellen'],
    ]);
    expect(textOf(one(facts, 'kv__note'))).toBe('Haltestellen-IDs: 2160, 2161, 2162, 2193, 2195, 2196, 2198');
  });

  it('facts: the names of the stops once they are loaded, each on its line', async () => {
    const ctx = fakeCtx({ route: { name: 'incident', id: LINE31 }, now: state.now, ui: { [UI_STOP_LABELS]: await loadStopLabels() } });
    const facts = one(detailView(state, ctx), 'detail__facts');
    const value = kvRows(facts).find(([label]) => label === 'Betroffen')![1];
    expect(value.split('\n')).toContain('Schottenring U');
    expect(value.split('\n')).toHaveLength(6);
    expect(byClass(facts, 'kv__note')).toHaveLength(0);
  });

  it('timeline oldest first, timing with the snapshot note, sources with folded copies', () => {
    expect(byClass(tree, 'timeline__title').map(textOf)).toEqual([
      'Hier zuerst gesehen', 'Folgemeldung 1', 'Weiterer Teil dazugekommen', 'Weiterer Teil dazugekommen', 'Weiterer Teil dazugekommen',
    ]);
    expect(byClass(tree, 'timeline__text').every((n) => n.attrs.lang === 'de')).toBe(true);
    expect(findAll(one(tree, 'timeline'), (n) => n.tag === 'time')[0]!.attrs.datetime).toBe('2026-12-12T15:57:38.000Z');
    const timing = kvRows(one(tree, 'detail__timing'));
    expect(timing.map((r) => r[0])).toEqual([
      'Angegebener Beginn', 'Von der Quelle erstellt', 'Zuerst gesehen', 'Benachrichtigt', 'Beginn → Quelle', 'Quelle → zuerst gesehen', 'Gesehen → benachrichtigt',
    ]);
    expect(timing[3]).toEqual(['Benachrichtigt', '–']);
    expect(textOf(one(tree, 'detail__timing'))).toContain('Vom Snapshot-Job (Abruf alle 5 min, Zeit entsprechend grob).');
    expect(textOf(one(tree, 'detail__timing'))).toContain('Die Website sendet keine Benachrichtigungen.');
    expect(kvRows(one(tree, 'detail__sources'))[0]).toEqual(['Betreiber', 'Wiener Linien']);
    expect(kvRows(one(tree, 'detail__sources'))).toHaveLength(5);
  });

  it('actions: Melden opens the hub for this incident; the confirmation opens it with the preset', () => {
    const report = hrefOf({ name: 'report', incidentId: LINE31 });
    const actions = findAll(one(tree, 'actions'), (n) => n.tag === 'a');
    expect(actions.map((a) => [textOf(a), a.attrs.href])).toEqual([['Melden', report], ['Bestätigung für Arbeit/Schule', report]]);
    const c = fakeCtx({ route: { name: 'incident', id: LINE31 } });
    const t = detailView(state, c);
    const confirm = findAll(one(t, 'actions'), (n) => n.tag === 'a')[1]!;
    (confirm.attrs.onclick as () => void)();
    const draft = c.ui[DRAFT_KEY];
    expect(isDraft(draft) && draft.kind === 'CONFIRMATION' && draft.incidentId === LINE31 && draft.line === '31').toBe(true);
    // What was typed for this incident stays.
    c.setUi(DRAFT_KEY, { ...(draft as object), kind: 'DELAY', note: 'eigener Text' });
    (findAll(one(detailView(state, c), 'actions'), (n) => n.tag === 'a')[1]!.attrs.onclick as () => void)();
    expect(c.ui[DRAFT_KEY]).toMatchObject({ kind: 'CONFIRMATION', note: 'eigener Text' });
  });

  it('the attribution, never translated', () => {
    expect(textOf(one(tree, 'attribution'))).toBe('Datenquelle: Stadt Wien – data.wien.gv.at');
    expect(textOf(one(view(state, LINE31, 'en').tree, 'attribution'))).toBe('Datenquelle: Stadt Wien – data.wien.gv.at');
    // German on an English page too: read out as German
    expect(one(view(state, LINE31, 'en').tree, 'attribution').attrs.lang).toBe('de');
  });

  it('English words around the German source text', () => {
    const en = view(state, LINE31, 'en').tree;
    expect(findAll(en, (n) => n.tag === 'h2').map(textOf)).toEqual(['Original text', 'Timeline', 'Timing', 'Sources']);
    expect(textOf(one(en, 'quote'))).toBe('Linie 31: Nach einer Fahrtbehinderung kommt es zu unterschiedlichen Intervallen.');
    expect(textOf(one(en, 'detail__text'))).toContain('As published by the source, in German.');
  });
});

describe('an ÖBB incident (synthetic HimSearch answers)', () => {
  const stations = { '9900004': { name: 'Obersdorf Test', lat: 47.9, lon: 16.1 }, '9900005': { name: 'Wien Erfundenplatz', lat: 48.18, lon: 16.37 } };
  const state = fakeState({ scenario: 'him-catalog', stations });
  const him = golden<IncidentJson[]>('him-catalog', 'incidents.json').find((x) => x.key === 'oebb:him:9000002')!;

  it('markup is stripped to plain text with line breaks; no element comes from the text', () => {
    const { tree } = view(state, him.id);
    const quote = one(tree, 'quote');
    // The title is the incident's title (the h1), so only the body is quoted, as in the app.
    expect(textOf(quote)).toBe('Die Züge werden über die Ausweichstrecke umgeleitet.\nBitte rechnen Sie mit längeren Fahrzeiten.');
    expect(findAll(quote, (n) => ['b', 'br', 'script', 'img'].includes(n.tag))).toEqual([]);
    expect(kvRows(one(tree, 'detail__facts'))).toContainEqual(['ÖBB-Bahnhöfe', 'Obersdorf Test *\nWien Erfundenplatz']);
    expect(textOf(one(tree, 'detail__facts'))).toContain('* außerhalb Wiens');
    expect(textOf(one(tree, 'attribution'))).toBe('ÖBB-Meldungen: Quelle ÖBB');
    expect(textOf(one(tree, 'detail__timing'))).toContain('In diesem Browser.');
    // No confirmation for ÖBB; Melden only.
    expect(findAll(one(tree, 'actions'), (n) => n.tag === 'a').map(textOf)).toEqual(['Melden']);
  });

  it('a hostile text stays text, also in the real renderer', () => {
    const evil = structuredClone(him);
    evil.id = 'oebb:him:9000099@20261212T210100Z';
    evil.text = { ...evil.text, title: '<img src=x onerror=alert(1)>Titel', body: '<script>alert(2)</script><a href="javascript:x">Link</a>&lt;b&gt;fett&lt;/b&gt;' };
    const s = withIncident(state, evil);
    const { tree } = view(s, evil.id);
    expect(textOf(one(tree, 'quote'))).toBe('Titelalert(2)Link<b>fett</b>');
    const doc = fakeDocument();
    const root = doc.createElement('div');
    doc.body.appendChild(root);
    render(root, tree);
    for (const tag of ['script', 'img', 'b', 'iframe']) expect(root.querySelectorAll(`.quote ${tag}`), tag).toHaveLength(0);
    expect(root.querySelector('.quote')!.textContent).toBe('Titelalert(2)Link<b>fett</b>');
    expect(Array.from(root.querySelectorAll('a')).every((a) => !String(a.getAttribute('href') ?? '').startsWith('javascript'))).toBe(true);
  });
});

describe('lifts', () => {
  it('station, location, reason and the Wiener Linien window, verbatim', () => {
    const state = fakeState({ scenario: 'evening-20261212' });
    const id = 'wl:esc:ftazS_245@20261212T210949Z';
    const { tree } = view(state, id);
    const i = state.incident(id)!;
    expect(textOf(one(tree, 'quote'))).toBe(`Karlsplatz${i.parts.find((p) => p.type === 'DEVICE')!.text!.body}`);
    const facts = kvRows(one(tree, 'detail__facts'));
    expect(facts).toContainEqual(['Grund', 'An der Instandsetzung wird bereits gearbeitet.']);
    expect(facts).toContainEqual(['Zeitfenster laut Wiener Linien', '16.12.2026 20:45 – 17.12.2026 00:45']);
    expect(findAll(tree, (n) => n.tag === 'dd' && textOf(n) === 'An der Instandsetzung wird bereits gearbeitet.')[0]!.attrs.lang).toBe('de');
  });

  it('a resolved one says when and why it ended', () => {
    const state = fakeState({ scenario: 'evening-20261212' });
    const { tree } = view(state, 'wl:esc:ftazS_610@20261212T203500Z');
    const facts = kvRows(one(tree, 'detail__facts'));
    expect(facts[0]![0]).toBe('Beendet');
    expect(facts[0]![1]).toMatch(/^\d\d:\d\d · in zwei Antworten hintereinander nicht mehr enthalten$/);
    expect(textOf(one(tree, 'detail__chips'))).toContain('Beendet');
  });
});

describe('lookup', () => {
  const state = fakeState();

  it('an unknown id falls back by key, with "Neu aufgezeichnet seit …"', () => {
    expect(keyOfId(LINE31)).toBe('wl:lang:I20261212-0029');
    // the stamp never holds "@", a raw id may: the key ends at the last one
    expect(keyOfId('wl:lang:A@B@20261211T030500Z')).toBe('wl:lang:A@B');
    expect(keyOfId('wl:lang:no-stamp')).toBe('wl:lang:no-stamp');
    const old = 'wl:lang:I20261212-0029@20261211T030500Z';
    const { tree, ctx } = view(state, old);
    expect(textOf(findAll(tree, (n) => n.tag === 'h1')[0])).toBe('31: Falschparker');
    expect(textOf(one(tree, 'detail__notice'))).toBe('Neu aufgezeichnet seit 16:57: Das Aufzeichnungsfenster hat neu begonnen, es ist dieselbe Meldung.');
    // Actions and art follow the incident that was found.
    expect(hrefs(one(tree, 'actions'))[0]).toBe(hrefOf({ name: 'report', incidentId: LINE31 }));
    expect(ctx.calls).toContain(`art:"detail:${LINE31}",["bim"]`);
  });

  it('no incident with that key: "Nicht mehr im Aufzeichnungsfenster" and the way to the feed', () => {
    for (const lang of ['de', 'en'] as const) {
      const { tree } = view(state, 'wl:lang:I19990101-0001@19990101T000000Z', lang);
      const h1 = findAll(tree, (n) => n.tag === 'h1');
      expect(h1).toHaveLength(1);
      expect(textOf(h1[0])).toBe(lang === 'de' ? 'Nicht mehr im Aufzeichnungsfenster' : 'No longer in the recorded window');
      expect(hrefs(tree)).toContain('#/feed');
    }
  });
});

describe('every tracked incident', () => {
  it('renders in both languages with exactly one h1 and no type token in the timeline', () => {
    let count = 0;
    for (const s of trackedScenarios()) {
      const state = fakeState({ scenario: s });
      for (const i of golden<IncidentJson[]>(s, 'incidents.json')) {
        for (const lang of ['de', 'en'] as const) {
          const tree = detailView(state, fakeCtx({ route: { name: 'incident', id: i.id }, lang, now: state.now }));
          expect(findAll(tree, (n) => n.tag === 'h1'), `${s} ${i.id}`).toHaveLength(1);
          for (const t of byClass(tree, 'timeline__title')) expect(/[A-Z]{2,}/.test(textOf(t)), `${s} ${i.id} ${textOf(t)}`).toBe(false);
          count++;
        }
      }
    }
    expect(count).toBeGreaterThan(500);
  });
});
