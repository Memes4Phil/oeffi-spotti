// The Mehr view (website.md 5.7, 6.1 row E): the two source cards with the snapshot job's and this browser's
// details, settings that go through ctx.setSetting, clearing that needs the second tap, and the attribution and
// notes word for word.
import { describe, expect, it } from 'vitest';
import { REPO_URL, WORKFLOW_URL, findAll, textOf, type RecordedPollView, type VNode } from '../contract';
import { DEFAULT_NOW, fakeCtx, fakeState } from '../../test/support/golden';
import { fakeDocument } from '../../test/support/fakeDom';
import { render } from '../ui/dom';
import { CLEAR_KEY, CLEAR_RETURN_KEY, LICENSE_URL, moreView } from './more';

const byClass = (tree: VNode, cls: string): VNode[] =>
  findAll(tree, (n) => typeof n.attrs.class === 'string' && n.attrs.class.split(' ').includes(cls));
const one = (tree: VNode, cls: string): VNode => byClass(tree, cls)[0]!;
const kvRows = (tree: VNode): [string, string][] =>
  byClass(tree, 'kv__row').map((r) => [textOf(one(r, 'kv__label')), textOf(one(r, 'kv__value'))]);
const button = (tree: VNode, text: string): VNode => {
  const found = findAll(tree, (n) => n.tag === 'button' && textOf(n) === text);
  expect(found, text).toHaveLength(1);
  return found[0]!;
};
const click = (n: VNode): void => (n.attrs.onclick as () => void)();
const cards = (tree: VNode): VNode[] => byClass(tree, 'source');

describe('sources', () => {
  const recent: RecordedPollView[] = [
    { at: DEFAULT_NOW - 60_000, outcome: 'OK', why: '', reason: 'change', n: 113, appeared: 2, changed: 1, gone: 3 },
    { at: DEFAULT_NOW - 360_000, outcome: 'REFUSED', why: 'mc_316', reason: 'failure', n: null, appeared: 0, changed: 0, gone: 0 },
    { at: DEFAULT_NOW - 960_000, outcome: 'OK', why: '', reason: 'heartbeat', n: 112, appeared: 0, changed: 0, gone: 0 },
  ];
  const state = fakeState({ wl: { recent } });
  const tree = moreView(state, fakeCtx({ now: state.now }));

  it('one h1, three sections', () => {
    expect(findAll(tree, (n) => n.tag === 'h1').map(textOf)).toEqual(['Mehr']);
    expect(byClass(tree, 'section-header').map(textOf)).toEqual(['Quellen', 'Einstellungen', 'Über']);
  });

  it('Wiener Linien through the snapshot job: state, times, window, file, job, recorded checks, the workflow link', () => {
    const wl = cards(tree)[0]!;
    expect(textOf(one(wl, 'source__name'))).toBe('Wiener Linien');
    expect(textOf(one(wl, 'source__state'))).toBe('aktuell');
    expect(textOf(one(wl, 'source__line'))).toBe('über den Snapshot-Job auf GitHub · Stand 16:57 · gerade eben');
    const rows = Object.fromEntries(kvRows(wl));
    expect(rows['Letzte Antwort']).toBe('16:57:38 · OK');
    expect(rows['Letzte gute Antwort']).toBe('16:57:38 · gerade eben');
    expect(rows['Einträge']).toBe('113');
    expect(rows['Fehlversuche in Folge']).toBe('0');
    expect(rows['Grund (wie protokolliert)']).toBe('–');
    expect(rows['Aufzeichnungsfenster']).toBe('16:57 bis 16:57');
    expect(rows['Dateigröße']).toBe('403 kB');
    expect(rows['Geladen']).toBe('16:57:33');
    expect(rows['Nächstes Laden']).toBe('17:00:08');
    expect(rows['Job-Version']).toBe('1.0.0');
    expect(rows['Zeitplan (UTC)']).toBe('3-58/5 * * * *');
    expect(rows['Herzschlag']).toBe('spätestens alle 10 min ein Eintrag');
    expect(rows['Größe des Repositorys']).toBe('5,0 MB');
    expect(byClass(wl, 'polls__row').map((r) => [...r.children].map((c) => textOf(c)))).toEqual([
      ['16:56:38', 'OK', '+2 ~1 −3 · 113 Einträge', 'Änderung'],
      ['16:51:38', 'abgelehnt (mc_316)', '', 'Fehler'],
      ['16:41:38', 'OK', '+0 ~0 −0 · 112 Einträge', 'Herzschlag'],
    ]);
    expect(textOf(wl)).toContain('Wie die Verzögerung entsteht: Der Job fragt alle 5 min ab, GitHub verzögert oder überspringt Läufe');
    const links = findAll(wl, (n) => n.tag === 'a');
    expect(links.map((a) => [a.attrs.href, a.attrs.target, a.attrs.rel])).toEqual([[WORKFLOW_URL, '_blank', 'noopener noreferrer']]);
  });

  it('ÖBB from this browser: next request, config, stored size, observed since', () => {
    const oebb = cards(tree)[1]!;
    expect(textOf(one(oebb, 'source__name'))).toBe('ÖBB');
    const rows = Object.fromEntries(kvRows(oebb));
    expect(rows['Nächste Anfrage erlaubt']).toBe('16:58:18');
    expect(rows['Konfiguration']).toBe('aufgezeichneter Wert');
    expect(rows['Gespeichert in diesem Browser']).toBe('47 kB');
    expect(rows['Beobachtet seit']).toBeUndefined();
    expect(textOf(oebb)).toContain('Höchstens eine Anfrage pro Minute über alle Tabs');
    // With ÖBB events, the oldest one (this browser's first recorded poll) is the start of the observation.
    const him = fakeState({ scenario: 'him-catalog' });
    const o = Object.fromEntries(kvRows(cards(moreView(him, fakeCtx({ now: him.now })))[1]!));
    expect(o['Beobachtet seit']).toBe('22:00');
  });

  it('failing and switched-off sources say so, with their tokens', () => {
    const s = fakeState({
      wl: {
        freshness: 'JOB_STOPPED', why: 'job_error:record',
        snapshot: { ...fakeState().health.wl.snapshot!, fromCache: true, loadError: 'http_404', job: { ...fakeState().health.wl.snapshot!.job!, error: { token: 'job_error:record', at: '2026-12-12T16:00:00.000+01:00' } } },
      },
      oebb: {
        freshness: 'OFF', state: { ...fakeState().health.oebb.state!, consecutiveFails: 2, down: false, outcome: 'REFUSED', why: 'err_auth' },
        why: 'err_auth', configFrom: 'live', configReadAt: DEFAULT_NOW - 7_200_000, nextAt: DEFAULT_NOW + 240_000, lastAttemptAt: DEFAULT_NOW - 60_000,
      },
    });
    const t = moreView(s, fakeCtx({ now: s.now }));
    const [wl, oebb] = cards(t);
    expect(textOf(one(wl!, 'source__state'))).toBe('Snapshot-Job gestoppt');
    const w = Object.fromEntries(kvRows(wl!));
    expect(w['Grund (wie protokolliert)']).toBe('job_error:record');
    expect(w['Ladefehler']).toBe('http_404');
    expect(w['Geladen']).toBe('16:57:33 · aus dem Browser-Cache (offline)');
    expect(w['Snapshot-Job: Fehler (job_error:record)']).toBe('16:00');
    expect(textOf(one(oebb!, 'source__state'))).toBe('aus');
    const o = Object.fromEntries(kvRows(oebb!));
    expect(o['Letzte Antwort']).toBe('16:56:38 · abgelehnt (err_auth)');
    expect(o['Fehlversuche in Folge']).toBe('2');
    expect(o['Wartezeit nach Fehlern']).toBe('5 min 00 s');
    expect(o['Konfiguration']).toBe('live gelesen, vor 2 h');
  });

  it('"Jetzt aktualisieren" asks the radar, which keeps to its gates', () => {
    const ctx = fakeCtx({ now: state.now });
    click(button(moreView(state, ctx), 'Jetzt aktualisieren'));
    expect(ctx.calls).toContain('refresh:');
  });
});

describe('settings', () => {
  it('language, drawings and ÖBB live go through ctx.setSetting', () => {
    const state = fakeState();
    const ctx = fakeCtx({ now: state.now });
    const t = () => moreView(state, ctx);
    expect(findAll(byClass(t(), 'setting')[0]!, (n) => n.tag === 'button').map((b) => [textOf(b), b.attrs['aria-pressed']])).toEqual([
      ['Automatisch', true], ['Deutsch', false], ['English', false],
    ]);
    click(button(t(), 'English'));
    click(button(t(), 'Linien'));
    const sw = findAll(t(), (n) => n.attrs.role === 'switch')[0]!;
    expect(sw.attrs['aria-checked']).toBe(true);
    click(sw);
    expect(ctx.calls.filter((c) => c.startsWith('setSetting:'))).toEqual([
      'setSetting:"lang","en"', 'setSetting:"artStyle","lines"', 'setSetting:"oebbLive",false',
    ]);
    const after = t();
    expect(findAll(after, (n) => n.attrs.role === 'switch')[0]!.attrs['aria-checked']).toBe(false);
    expect(textOf(after)).toContain('Aus: ÖBB ist aus, und die Seite meldet nie „Keine Störungen“.');
  });

  it('clearing this browser’s data needs the second tap and lists what goes', () => {
    const state = fakeState();
    const ctx = fakeCtx({ now: state.now });
    const t = () => moreView(state, ctx);
    click(button(t(), 'Daten dieses Browsers löschen'));
    expect(ctx.calls).not.toContain('clearLocalData:');
    expect(ctx.ui[CLEAR_KEY]).toBe(true);
    expect(textOf(one(t(), 'setting__warn'))).toBe('Gelöscht werden: die Einstellungen, die ÖBB-Meldungen und ihr Abrufprotokoll, die Anfragesperre und die Konfiguration für ÖBB und der Zeitpunkt deines letzten Besuchs. Die Wiener-Linien-Daten liegen auf GitHub und bleiben dort.');
    click(button(t(), 'Abbrechen'));
    expect(ctx.calls).not.toContain('clearLocalData:');
    expect(ctx.ui[CLEAR_KEY]).toBe(false);
    click(button(t(), 'Daten dieses Browsers löschen'));
    click(button(t(), 'Ja, löschen'));
    expect(ctx.calls.filter((c) => c === 'clearLocalData:')).toHaveLength(1);
    expect(ctx.calls).toContain(`toast:${JSON.stringify('Daten dieses Browsers gelöscht')}`);
    expect(ctx.ui[CLEAR_KEY]).toBe(false);
  });

  it('the keyboard focus never falls to the page body: Abbrechen takes it, and the clear button gets it back', () => {
    const state = fakeState();
    const ctx = fakeCtx({ now: state.now });
    const doc = fakeDocument();
    const root = doc.createElement('div');
    doc.body.appendChild(root);
    const draw = () => render(root, moreView(state, ctx));
    const el = (text: string) => Array.from(root.querySelectorAll('button')).find((b) => b.textContent === text)!;
    draw();
    expect(doc.activeElement).toBe(doc.body);        // opening Mehr moves no focus to the clear button
    el('Daten dieses Browsers löschen').focus();
    click(button(moreView(state, ctx), 'Daten dieses Browsers löschen'));
    draw();
    expect(doc.activeElement).toBe(el('Abbrechen'));
    click(button(moreView(state, ctx), 'Abbrechen'));
    draw();
    expect(doc.activeElement).toBe(el('Daten dieses Browsers löschen'));
    draw();                                          // a later render leaves the focus alone
    expect(ctx.ui[CLEAR_RETURN_KEY]).toBe(false);
    click(button(moreView(state, ctx), 'Daten dieses Browsers löschen'));
    draw();
    el('Ja, löschen').focus();
    click(button(moreView(state, ctx), 'Ja, löschen'));
    draw();
    expect(doc.activeElement).toBe(el('Daten dieses Browsers löschen'));
  });
});

describe('about', () => {
  for (const lang of ['de', 'en'] as const) {
    it(`attribution and notes word for word (${lang})`, () => {
      const state = fakeState();
      const t = moreView(state, fakeCtx({ lang, now: state.now }));
      const about = one(t, 'about');
      expect(textOf(one(about, 'about__attr'))).toBe('Datenquelle: Stadt Wien – data.wien.gv.at');
      expect(one(about, 'about__attr').attrs.lang).toBe('de');
      // each language named in itself, read out in that language
      const pills = byClass(t, 'chip__pill').filter((p) => ['Deutsch', 'English'].includes(textOf(p)));
      expect(pills.map((p) => [textOf(p), p.attrs.lang])).toEqual([['Deutsch', 'de'], ['English', 'en']]);
      const lines = byClass(about, 'about__line').map(textOf);
      if (lang === 'de') {
        expect(lines).toEqual([
          'Lizenz CC BY 4.0öffnet eine andere Websiteverändert: normalisiert und zusammengefasst; Originaltexte unverändert',
          'ÖBB-Meldungen: Quelle ÖBB, direkt von diesem Browser abgerufen und nur hier gespeichert',
          'Diese Seite lädt nur von GitHub und fahrplan.oebb.at; Einstellungen und ÖBB-Meldungen bleiben in diesem Browser.',
          'GitHub schaltet geplante Workflows nach 60 Tagen ohne Aktivität im Repository ab. Dann zeigt die Seite „Snapshot-Job gestoppt“; auf der Workflow-Seite schaltet „Enable workflow“ ihn wieder ein.',
        ]);
      } else {
        expect(lines[1]).toBe('ÖBB messages: source ÖBB, fetched straight from this browser and stored only here');
      }
      expect(findAll(about, (n) => n.tag === 'a').map((a) => a.attrs.href)).toEqual([LICENSE_URL, WORKFLOW_URL, REPO_URL]);
      expect(Object.fromEntries(kvRows(about))[lang === 'de' ? 'Version' : 'Version']).toMatch(/^[0-9a-f]{7}$|^local$/);
      expect(findAll(t, (n) => n.tag === 'h1')).toHaveLength(1);
    });
  }
});
