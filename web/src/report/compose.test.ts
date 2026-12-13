// The report text (website.md 5.6, 6.1 row E): exact German texts for a Wiener Linien line, a lift, an ÖBB
// message, no context and a confirmation; the draft prefill; Vienna times whatever the device zone.
import { describe, expect, it } from 'vitest';
import type { IncidentJson, StationInfo } from '../contract';
import { golden, DEFAULT_NOW } from '../../test/support/golden';
import {
  composeEvidence, composeReport, draftFrom, isDraft, parseViennaInput, referenceOf, storedDraft, viennaInputValue, DRAFT_KEY,
  type ReportDraft,
} from './compose';

const incidents = (s: string) => golden<IncidentJson[]>(s, 'incidents.json');
const line31 = () => incidents('pc-1657').find((x) => x.id.startsWith('wl:lang:I20261212-0029@'))!;
const lift = () => incidents('pc-1657').find((x) => x.kind === 'LIFT' && x.title === 'Volkstheater')!;
const him7 = () => incidents('him-adhoc-comp').find((x) => x.key === 'oebb:him:9000007')!;

/** Synthetic station names and places for the ÖBB scenarios (the browser learns them from the messages). */
const STATIONS: Record<string, StationInfo> = {
  '9900002': { name: 'Wien Musterstraße', lat: 48.2101234, lon: 16.3709876 },
  '9900005': { name: 'Wien Erfundenplatz', lat: 48.1855555, lon: 16.3766666 },
};

/** The line-18 case of the design: a control-centre message I20261213-0031, "18: Verkehrsunfall". */
function line18(): IncidentJson {
  const i = structuredClone(line31());
  i.id = 'wl:lang:I20261213-0031@20261213T145700Z';
  i.key = 'wl:lang:I20261213-0031';
  i.title = '18: Verkehrsunfall';
  i.lines = [{ id: 118, name: '18', type: 'ptTram' }];
  i.parts = i.parts.map((p) => (p.type === 'MESSAGE' ? { ...p, id: 'wl:lang:I20261213-0031@20261213T145700Z', key: 'wl:lang:I20261213-0031' } : p));
  return i;
}

describe('composeReport', () => {
  it('the design example: a confirmation for line 18, every field', () => {
    const i = line18();
    const d: ReportDraft = {
      incidentId: i.id, operator: 'WL', line: '18', direction: 'Burggasse-Stadthalle', stop: 'Westbahnhof',
      at: Date.parse('2026-12-13T15:56:00+01:00'), kind: 'CONFIRMATION', note: '…',
    };
    expect(composeReport(d, i)).toBe([
      'Störung Linie 18 am 13.12.2026',
      '',
      'Linie: 18',
      'Richtung: Burggasse-Stadthalle',
      'Haltestelle: Westbahnhof',
      'Zeit: 13.12.2026, 15:56 Uhr',
      'Meldung der Wiener Linien: „18: Verkehrsunfall“ (Referenz I20261213-0031)',
      'Beobachtung: …',
      '',
      'Ich ersuche um eine Bestätigung dieser Störung für meinen Arbeitgeber bzw. meine Schule.',
    ].join('\n'));
  });

  it('a Wiener Linien line as prefilled: empty fields left out, the root id although only a follow-up was seen', () => {
    const i = line31();
    expect(referenceOf(i)).toBe('I20261212-0029');
    expect(composeReport(draftFrom(i, {}, DEFAULT_NOW), i)).toBe([
      'Störung Linie 31 am 12.12.2026',
      '',
      'Linie: 31',
      'Zeit: 12.12.2026, 16:57 Uhr',
      'Meldung der Wiener Linien: „31: Falschparker“ (Referenz I20261212-0029)',
    ].join('\n'));
  });

  it('the closing request only for a confirmation; the first line names the kind', () => {
    const i = line31();
    const d = draftFrom(i, {}, DEFAULT_NOW);
    const first = (kind: ReportDraft['kind']) => composeReport({ ...d, kind }, i).split('\n')[0];
    expect(first('DELAY')).toBe('Verspätung Linie 31 am 12.12.2026');
    expect(first('CANCELLED')).toBe('Ausfall Linie 31 am 12.12.2026');
    expect(first('DISRUPTION')).toBe('Störung Linie 31 am 12.12.2026');
    expect(first('CONFIRMATION')).toBe('Störung Linie 31 am 12.12.2026');
    expect(first('OTHER')).toBe('Hinweis Linie 31 am 12.12.2026');
    for (const kind of ['DELAY', 'CANCELLED', 'DISRUPTION', 'FACILITY', 'OTHER'] as const) {
      expect(composeReport({ ...d, kind }, i), kind).not.toContain('Ich ersuche');
    }
    expect(composeReport({ ...d, kind: 'CONFIRMATION' }, i).endsWith('\n\nIch ersuche um eine Bestätigung dieser Störung für meinen Arbeitgeber bzw. meine Schule.')).toBe(true);
  });

  it('a Wiener Linien lift: the station, the lines, where it is, the device id as reference', () => {
    const i = lift();
    const d = draftFrom(i, {}, DEFAULT_NOW);
    expect(d).toMatchObject({ kind: 'FACILITY', line: 'U2, U3', stop: 'Volkstheater', operator: 'WL' });
    expect(composeReport(d, i)).toBe([
      'Aufzug außer Betrieb Station Volkstheater am 12.12.2026',
      '',
      'Linie: U2, U3',
      'Haltestelle: Volkstheater',
      'Zeit: 12.12.2026, 16:57 Uhr',
      'Meldung der Wiener Linien: „Volkstheater, Ausgang Neustiftgasse - U2 Bahnsteig Fahrtrichtung Karlsplatz“ (Referenz ftazS_1016592)',
    ].join('\n'));
  });

  it('an escalator says so in the first line', () => {
    const esc = incidents('pc-1657').find((x) => x.id === 'wl:esc:ftazS_1017114@20261212T155738Z')!;
    expect(composeReport(draftFrom(esc, {}, DEFAULT_NOW), esc).split('\n')[0]).toBe('Rolltreppe außer Betrieb Station Kagraner Platz am 12.12.2026');
  });

  it('an ÖBB message: the station from this browser (Vienna first), the hid as reference', () => {
    const i = him7();
    const d = draftFrom(i, STATIONS, DEFAULT_NOW);
    expect(d).toMatchObject({ operator: 'OEBB', line: '', stop: 'Wien Musterstraße', kind: 'OTHER' });
    expect(composeReport({ ...d, kind: 'DELAY' }, i)).toBe([
      'Verspätung Haltestelle Wien Musterstraße am 12.12.2026',
      '',
      'Haltestelle: Wien Musterstraße',
      'Zeit: 12.12.2026, 16:57 Uhr',
      'Meldung der ÖBB: „Störung zwischen Wien Musterstraße und Wien Erfundenplatz“ (Referenz HIM_FREETEXT_9000007)',
    ].join('\n'));
    // Without names in this browser the stop stays free.
    expect(draftFrom(i, {}, DEFAULT_NOW).stop).toBe('');
  });

  it('a display-only incident has no reference', () => {
    const i = incidents('pc-1657').find((x) => x.id.startsWith('wl:kurz:112:'))!;
    expect(referenceOf(i)).toBeNull();
    expect(composeReport(draftFrom(i, {}, DEFAULT_NOW), i).split('\n')[4]).toBe('Meldung der Wiener Linien: „12: Verkehrsunfall“');
  });

  it('no context: only the kind, the day and the time; then what was typed', () => {
    const d = draftFrom(null, {}, DEFAULT_NOW);
    expect(d).toEqual({ incidentId: null, operator: null, line: '', direction: '', stop: '', at: DEFAULT_NOW, kind: 'DELAY', note: '' });
    expect(composeReport(d, null)).toBe('Verspätung am 12.12.2026\n\nZeit: 12.12.2026, 16:57 Uhr');
    expect(composeReport({ ...d, stop: ' Karlsplatz ', note: 'Zug 20 min zu spät\nvoll', line: 'U1, U4' }, null)).toBe([
      'Verspätung Linien U1, U4 am 12.12.2026', '', 'Linie: U1, U4', 'Haltestelle: Karlsplatz', 'Zeit: 12.12.2026, 16:57 Uhr',
      'Beobachtung: Zug 20 min zu spät\nvoll',
    ].join('\n'));
    expect(composeReport({ ...d, stop: 'Karlsplatz' }, null).split('\n')[0]).toBe('Verspätung Haltestelle Karlsplatz am 12.12.2026');
  });

  it('a confirmation preset keeps the incident prefill', () => {
    expect(draftFrom(line31(), {}, DEFAULT_NOW, 'CONFIRMATION')).toMatchObject({ kind: 'CONFIRMATION', line: '31', incidentId: line31().id });
  });
});

describe('evidence template for ÖBB passenger rights', () => {
  it('blanks for train and times, the period and first sight from the incident', () => {
    const i = him7();
    expect(composeEvidence(draftFrom(i, STATIONS, DEFAULT_NOW), i)).toBe([
      'Nachweis Zugverspätung',
      '',
      'Zug: ________',
      'Haltestelle: Wien Musterstraße',
      'Planmäßige Zeit: ________',
      'Tatsächliche Zeit: ________',
      'Datum: 12.12.2026',
      'Meldung der ÖBB: „Störung zwischen Wien Musterstraße und Wien Erfundenplatz“ (Referenz HIM_FREETEXT_9000007)',
      'Zeitraum laut Meldung: 12.12.2026, 21:45 Uhr bis 13.12.2026, 02:00 Uhr',
      'Meldung zuerst gesehen: 12.12.2026, 22:01 Uhr',
    ].join('\n'));
    expect(composeEvidence(draftFrom(null, {}, DEFAULT_NOW), null).split('\n')).toHaveLength(7);
  });
});

describe('the time field, in Vienna whatever the device zone', () => {
  it('round trip, winter and summer', () => {
    for (const iso of ['2026-12-13T15:56:00+01:00', '2027-07-01T08:05:00+02:00', '2026-01-01T00:00:00+01:00']) {
      const ms = Date.parse(iso);
      const v = viennaInputValue(ms);
      expect(v, iso).toBe(iso.slice(0, 16));
      expect(parseViennaInput(v), iso).toBe(ms);
    }
  });

  it('the switch days: the doubled hour takes the earlier, a skipped time moves on by the hour', () => {
    expect(parseViennaInput('2027-10-31T02:30')).toBe(Date.parse('2027-10-31T02:30:00+02:00'));
    expect(parseViennaInput('2027-03-28T02:30')).toBe(Date.parse('2027-03-28T03:30:00+02:00'));
    expect(parseViennaInput('2027-03-28T01:59')).toBe(Date.parse('2027-03-28T01:59:00+01:00'));
  });

  it('unreadable values give null', () => {
    for (const v of ['', 'gestern', '2026-13-01T10:00', '2026-12-13 10:00', '2026-12-13T25:00']) expect(parseViennaInput(v), v).toBeNull();
  });
});

describe('the draft in the view state', () => {
  it('only a whole draft of the same incident is taken', () => {
    const d = draftFrom(line31(), {}, DEFAULT_NOW);
    expect(isDraft(d)).toBe(true);
    expect(isDraft({ ...d, kind: 'NOPE' })).toBe(false);
    expect(isDraft({ ...d, at: Number.NaN })).toBe(false);
    expect(isDraft(null)).toBe(false);
    expect(storedDraft({ [DRAFT_KEY]: d }, d.incidentId)).toEqual(d);
    expect(storedDraft({ [DRAFT_KEY]: d }, null)).toBeNull();
    expect(storedDraft({}, d.incidentId)).toBeNull();
  });
});
