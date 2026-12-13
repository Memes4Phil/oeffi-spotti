// The report hub view (website.md 5.6, 6.1 row E): prefilled from the incident, edits kept in the view state,
// the German preview, copy with its toast or the manual fallback, channels as real links that copy first and
// open natively, and the report text never in any href.
import { describe, expect, it } from 'vitest';
import { findAll, textOf, type IncidentJson, type RadarState, type VNode } from '../contract';
import { DEFAULT_NOW, fakeCtx, fakeState, golden } from '../../test/support/golden';
import { DRAFT_KEY, composeReport, draftFrom } from '../report/compose';
import { MANUAL_KEY, reportView } from './report';

const LINE31 = 'wl:lang:I20261212-0029@20261212T155738Z';
const byClass = (tree: VNode, cls: string): VNode[] =>
  findAll(tree, (n) => typeof n.attrs.class === 'string' && n.attrs.class.split(' ').includes(cls));
const one = (tree: VNode, cls: string): VNode => byClass(tree, cls)[0]!;
const byId = (tree: VNode, id: string): VNode => findAll(tree, (n) => n.attrs.id === id)[0]!;
const input = (node: VNode, value: string): void => (node.attrs.oninput as (ev: Event) => void)({ target: { value } } as unknown as Event);
const click = (node: VNode): void => (node.attrs.onclick as (ev?: Event) => void)({ preventDefault() { throw new Error('a channel must not be prevented'); } } as unknown as Event);
const channels = (tree: VNode): VNode[] => findAll(tree, (n) => n.tag === 'a' && typeof n.attrs['data-channel'] === 'string');
const flush = () => new Promise((r) => setTimeout(r, 0));

function setup(state: RadarState, incidentId: string | null, lang: 'de' | 'en' = 'de') {
  const ctx = fakeCtx({ route: { name: 'report', incidentId }, lang, now: state.now });
  return { ctx, tree: () => reportView(state, ctx) };
}

describe('the hub for a Wiener Linien incident', () => {
  const state = fakeState();
  const incident = state.incident(LINE31)!;

  it('prefilled from the incident; the preview is the German text; one h1', () => {
    const { tree } = setup(state, LINE31);
    const t = tree();
    expect(findAll(t, (n) => n.tag === 'h1').map(textOf)).toEqual(['Melden']);
    expect(byId(t, 'report-line').attrs.value).toBe('31');
    expect(byId(t, 'report-stop').attrs.value).toBe('');
    expect(byId(t, 'report-time').attrs.value).toBe('2026-12-12T16:57');
    expect(byId(t, 'report-time').attrs.type).toBe('datetime-local');
    const preview = one(t, 'report__preview');
    expect(preview.attrs.lang).toBe('de');
    expect(textOf(preview)).toBe(composeReport(draftFrom(incident, {}, DEFAULT_NOW), incident));
    // The context card leads back to the detail.
    expect(findAll(one(t, 'card'), () => true)[0]!.attrs.href).toBe(`#/i/${encodeURIComponent(LINE31)}`);
    // Every field has its label.
    for (const id of ['report-line', 'report-direction', 'report-stop', 'report-time', 'report-note']) {
      expect(findAll(t, (n) => n.tag === 'label' && n.attrs.for === id), id).toHaveLength(1);
    }
  });

  it('edits go to the view state and into the preview, never submitted', () => {
    const { ctx, tree } = setup(state, LINE31);
    input(byId(tree(), 'report-direction'), 'Burggasse-Stadthalle');
    input(byId(tree(), 'report-stop'), 'Westbahnhof');
    input(byId(tree(), 'report-note'), 'Zug steht seit 10 min');
    input(byId(tree(), 'report-time'), '2026-12-12T15:56');
    click(findAll(tree(), (n) => n.tag === 'button' && textOf(n) === 'Bestätigung')[0]!);
    expect(ctx.ui[DRAFT_KEY]).toMatchObject({
      incidentId: LINE31, direction: 'Burggasse-Stadthalle', stop: 'Westbahnhof', note: 'Zug steht seit 10 min',
      at: Date.parse('2026-12-12T15:56:00+01:00'), kind: 'CONFIRMATION',
    });
    const text = textOf(one(tree(), 'report__preview'));
    expect(text).toBe([
      'Störung Linie 31 am 12.12.2026', '', 'Linie: 31', 'Richtung: Burggasse-Stadthalle', 'Haltestelle: Westbahnhof',
      'Zeit: 12.12.2026, 15:56 Uhr', 'Meldung der Wiener Linien: „31: Falschparker“ (Referenz I20261212-0029)',
      'Beobachtung: Zug steht seit 10 min', '', 'Ich ersuche um eine Bestätigung dieser Störung für meinen Arbeitgeber bzw. meine Schule.',
    ].join('\n'));
    // An unreadable time keeps the last one; "Jetzt" sets the clock.
    input(byId(tree(), 'report-time'), '');
    expect((ctx.ui[DRAFT_KEY] as { at: number }).at).toBe(Date.parse('2026-12-12T15:56:00+01:00'));
    click(findAll(tree(), (n) => n.tag === 'button' && textOf(n) === 'Jetzt')[0]!);
    expect((ctx.ui[DRAFT_KEY] as { at: number }).at).toBe(state.now);
    // The confirmation puts its form first.
    expect(channels(tree())[0]!.attrs['data-channel']).toBe('wl-confirm');
    // Nothing on the page is a form.
    expect(findAll(tree(), (n) => n.tag === 'form')).toEqual([]);
  });

  it('a draft of another incident is not taken', () => {
    const { ctx, tree } = setup(state, LINE31);
    ctx.setUi(DRAFT_KEY, { ...draftFrom(null, {}, DEFAULT_NOW), note: 'anderes' });
    expect(byId(tree(), 'report-note').attrs.value).toBe('');
    expect(byId(tree(), 'report-line').attrs.value).toBe('31');
  });

  it('"Text kopieren" copies and shows the toast; a failed copy shows the text selected in a read-only field', async () => {
    const { ctx, tree } = setup(state, LINE31);
    const text = textOf(one(tree(), 'report__preview'));
    click(findAll(tree(), (n) => n.tag === 'button' && textOf(n) === 'Text kopieren')[0]!);
    await flush();
    expect(ctx.calls).toContain(`copy:${JSON.stringify(text)}`);
    expect(ctx.calls).toContain(`toast:${JSON.stringify('Text kopiert – im Formular einfügen')}`);
    expect(byClass(tree(), 'report__manual')).toEqual([]);

    const failing = { ...ctx, copy: () => Promise.resolve(false) };
    click(findAll(reportView(state, failing), (n) => n.tag === 'button' && textOf(n) === 'Text kopieren')[0]!);
    await flush();
    expect(ctx.ui[MANUAL_KEY]).toBe(true);
    const manual = byId(tree(), 'report-manual');
    expect(manual.tag).toBe('textarea');
    expect(manual.attrs.readonly).toBe(true);
    expect(manual.attrs.value).toBe(text);
    expect(textOf(one(tree(), 'report__manual'))).toContain('Bitte manuell kopieren');
    // A later copy that works takes the field away again.
    click(findAll(tree(), (n) => n.tag === 'button' && textOf(n) === 'Text kopieren')[0]!);
    await flush();
    expect(ctx.ui[MANUAL_KEY]).toBe(false);
    expect(byClass(tree(), 'report__manual')).toEqual([]);
  });

  it('channels are real links: web ones in a new tab without referrer; a tap copies first and is not prevented', async () => {
    const { ctx, tree } = setup(state, LINE31);
    const links = channels(tree());
    expect(links.map((a) => [a.attrs['data-channel'], a.attrs.href, a.attrs.target ?? null, a.attrs.rel ?? null])).toEqual([
      ['wl-feedback', 'https://helpcenter.wienerlinien.at/s/lob?language=de', '_blank', 'noopener noreferrer'],
      ['wl-confirm', 'https://helpcenter.wienerlinien.at/s/stoerungsbestaetigung?language=de', '_blank', 'noopener noreferrer'],
      ['wl-phone', 'tel:+4317909100', null, null],
      ['sagswien', 'https://play.google.com/store/apps/details?id=at.gv.wien.sagswien.app.droid', '_blank', 'noopener noreferrer'],
    ]);
    expect(textOf(links[2]!)).toContain('+43 1 7909 100');
    const text = textOf(one(tree(), 'report__preview'));
    click(links[1]!);
    expect(ctx.calls).toContain(`copy:${JSON.stringify(text)}`);
    await flush();
    expect(ctx.calls.filter((c) => c.startsWith('toast:'))).toEqual([`toast:${JSON.stringify('Text kopiert – im Formular einfügen')}`]);
  });

  it('English words around a German text', () => {
    const { tree } = setup(state, LINE31, 'en');
    const t = tree();
    expect(findAll(t, (n) => n.tag === 'h1').map(textOf)).toEqual(['Report']);
    expect(textOf(one(t, 'report__preview')).startsWith('Störung Linie 31 am 12.12.2026')).toBe(true);
    expect(findAll(t, (n) => n.tag === 'label').map(textOf)).toEqual(['Line', 'Direction', 'Stop', 'Time', 'What you saw']);
  });
});

describe('the hub for an ÖBB message', () => {
  const stations = { '9900002': { name: 'Wien Musterstraße', lat: 48.2101234, lon: 16.3709876 }, '9900005': { name: 'Wien Erfundenplatz', lat: 48.18, lon: 16.37 } };
  const state = fakeState({ scenario: 'him-adhoc-comp', stations });
  const him = golden<IncidentJson[]>('him-adhoc-comp', 'incidents.json').find((x) => x.key === 'oebb:him:9000007')!;

  it('the station from this browser, the ÖBB channels with Maps and OpenStreetMap, the evidence template', async () => {
    const { ctx, tree } = setup(state, him.id);
    const t = tree();
    expect(byId(t, 'report-stop').attrs.value).toBe('Wien Musterstraße');
    expect(channels(t).map((a) => a.attrs['data-channel'])).toEqual(['oebb-service', 'oebb-phone', 'oebb-compensation', 'maps', 'osm-note', 'sagswien']);
    expect(textOf(channels(t)[1]!)).toContain('05-1717');
    const evidence = byClass(t, 'report__preview')[1]!;
    expect(textOf(evidence).split('\n')[0]).toBe('Nachweis Zugverspätung');
    // The passenger-rights link copies the evidence template, the others the report.
    click(channels(t)[2]!);
    expect(ctx.calls).toContain(`copy:${JSON.stringify(textOf(evidence))}`);
    click(channels(t)[0]!);
    expect(ctx.calls).toContain(`copy:${JSON.stringify(textOf(byClass(t, 'report__preview')[0]!))}`);
    await flush();
  });
});

describe('without context', () => {
  it('says so, offers both operators, and an unknown id says it is gone', () => {
    const state = fakeState();
    const none = setup(state, null).tree();
    expect(textOf(one(none, 'report__note'))).toContain('Ohne Bezug zu einer Meldung');
    expect(channels(none).map((a) => a.attrs['data-channel'])).toEqual([
      'wl-feedback', 'wl-confirm', 'wl-phone', 'oebb-service', 'oebb-phone', 'oebb-compensation', 'sagswien',
    ]);
    expect(textOf(one(none, 'report__preview'))).toBe('Verspätung am 12.12.2026\n\nZeit: 12.12.2026, 16:57 Uhr');
    const gone = setup(state, 'wl:lang:I19990101-0001@19990101T000000Z').tree();
    expect(textOf(one(gone, 'report__note'))).toBe('Diese Meldung ist nicht mehr im Aufzeichnungsfenster.');
  });
});

describe('the report text never goes into an address', () => {
  it('no href carries the text or what was typed, for any incident of the default scenario', () => {
    const state = fakeState();
    const secret = 'Geheimnotiz 4711';
    const ids = [null, ...golden<IncidentJson[]>('pc-1657', 'incidents.json').map((i) => i.id)];
    let checked = 0;
    for (const id of ids) {
      const { tree } = setup(state, id);
      input(byId(tree(), 'report-note'), secret);
      input(byId(tree(), 'report-direction'), 'Richtung Geheimgasse');
      const t = tree();
      const text = textOf(one(t, 'report__preview'));
      for (const a of findAll(t, (n) => typeof n.attrs.href === 'string')) {
        const href = a.attrs.href as string;
        for (const s of [text, encodeURIComponent(text), secret, encodeURIComponent(secret), 'Geheim']) {
          expect(href.includes(s), `${id ?? 'none'}: ${a.attrs['data-channel'] ?? href}`).toBe(false);
        }
        checked++;
      }
    }
    expect(checked).toBeGreaterThan(100);
  });
});
