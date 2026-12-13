// The channels of the report hub (website.md 5.6, 6.1 row E): exact addresses per case, every one from the
// brief's list; no form and no request under web/src/report; the report text never in an address.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import type { IncidentJson, StationInfo } from '../contract';
import { golden, DEFAULT_NOW } from '../../test/support/golden';
import { channelsFor, mapsUrl, osmNoteUrl, type Channel } from './channels';
import { composeReport, draftFrom, type ReportDraft } from './compose';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const incidents = (s: string) => golden<IncidentJson[]>(s, 'incidents.json');
const line31 = () => incidents('pc-1657').find((x) => x.id.startsWith('wl:lang:I20261212-0029@'))!;
const lift = () => incidents('pc-1657').find((x) => x.kind === 'LIFT' && x.title === 'Volkstheater')!;
const him7 = () => incidents('him-adhoc-comp').find((x) => x.key === 'oebb:him:9000007')!;

const STATIONS: Record<string, StationInfo> = {
  '9900002': { name: 'Wien Musterstraße', lat: 48.2101234, lon: 16.3709876 },
  '9900005': { name: 'Wien Erfundenplatz', lat: 48.1855555, lon: 16.3766666 },
};

const WL_CONFIRM = 'https://helpcenter.wienerlinien.at/s/stoerungsbestaetigung?language=de';
const WL_FEEDBACK = 'https://helpcenter.wienerlinien.at/s/lob?language=de';
const WL_PHONE = 'tel:+4317909100';
const OEBB_SERVICE = 'https://www.oebb.at/de/reiseplanung-services/kundenservice';
const OEBB_PHONE = 'tel:+4351717';
const OEBB_COMPENSATION = 'https://www.oebb.at/de/reiseplanung-services/nach-ihrer-reise/fahrgastrechte/zugverspaetungen';
const SAGS_STORE = 'https://play.google.com/store/apps/details?id=at.gv.wien.sagswien.app.droid';
const SAGS_APP = 'intent://#Intent;package=at.gv.wien.sagswien.app.droid;S.browser_fallback_url=https%3A%2F%2Fplay.google.com%2Fstore%2Fapps%2Fdetails%3Fid%3Dat.gv.wien.sagswien.app.droid;end';

const table = (list: Channel[]) => list.map((c) => [c.id, c.group, c.kind, c.href]);

describe('channelsFor', () => {
  it('a Wiener Linien line: feedback, confirmation, phone, then the city', () => {
    const i = line31();
    expect(table(channelsFor(draftFrom(i, {}, DEFAULT_NOW), i, {}, 'other'))).toEqual([
      ['wl-feedback', 'WL', 'web', WL_FEEDBACK],
      ['wl-confirm', 'WL', 'web', WL_CONFIRM],
      ['wl-phone', 'WL', 'tel', WL_PHONE],
      ['sagswien', 'CITY', 'web', SAGS_STORE],
    ]);
  });

  it('a confirmation puts the confirmation form first; Android opens the Sag’s Wien app', () => {
    const i = line31();
    expect(table(channelsFor(draftFrom(i, {}, DEFAULT_NOW, 'CONFIRMATION'), i, {}, 'android'))).toEqual([
      ['wl-confirm', 'WL', 'web', WL_CONFIRM],
      ['wl-feedback', 'WL', 'web', WL_FEEDBACK],
      ['wl-phone', 'WL', 'tel', WL_PHONE],
      ['sagswien', 'CITY', 'app', SAGS_APP],
    ]);
  });

  it('a Wiener Linien lift: feedback and phone, the station on Google Maps', () => {
    const i = lift();
    expect(table(channelsFor(draftFrom(i, {}, DEFAULT_NOW), i, {}, 'other'))).toEqual([
      ['wl-feedback', 'WL', 'web', WL_FEEDBACK],
      ['wl-phone', 'WL', 'tel', WL_PHONE],
      ['maps', 'MAP', 'web', 'https://www.google.com/maps/search/?api=1&query=Volkstheater%20Wien'],
      ['sagswien', 'CITY', 'web', SAGS_STORE],
    ]);
  });

  it('an ÖBB message: service, phone 05-1717, passenger rights, Maps and an OpenStreetMap note at the station', () => {
    const i = him7();
    expect(table(channelsFor(draftFrom(i, STATIONS, DEFAULT_NOW), i, STATIONS, 'other'))).toEqual([
      ['oebb-service', 'OEBB', 'web', OEBB_SERVICE],
      ['oebb-phone', 'OEBB', 'tel', OEBB_PHONE],
      ['oebb-compensation', 'OEBB', 'web', OEBB_COMPENSATION],
      ['maps', 'MAP', 'web', 'https://www.google.com/maps/search/?api=1&query=Wien%20Musterstra%C3%9Fe%20Wien'],
      ['osm-note', 'MAP', 'web', 'https://www.openstreetmap.org/note/new#map=18/48.21012/16.37099'],
      ['sagswien', 'CITY', 'web', SAGS_STORE],
    ]);
    // The note goes to the station named in the draft when there is one.
    const d: ReportDraft = { ...draftFrom(i, STATIONS, DEFAULT_NOW), stop: 'Wien Erfundenplatz' };
    expect(channelsFor(d, i, STATIONS, 'other').find((c) => c.id === 'osm-note')!.href).toBe('https://www.openstreetmap.org/note/new#map=18/48.18556/16.37667');
    // Without coordinates in this browser there is no note, and without a stop no Maps.
    const bare = channelsFor(draftFrom(i, {}, DEFAULT_NOW), i, {}, 'other').map((c) => c.id);
    expect(bare).toEqual(['oebb-service', 'oebb-phone', 'oebb-compensation', 'sagswien']);
  });

  it('no context: the channels of both operators', () => {
    expect(channelsFor(draftFrom(null, {}, DEFAULT_NOW), null, {}, 'other').map((c) => c.id)).toEqual([
      'wl-feedback', 'wl-confirm', 'wl-phone', 'oebb-service', 'oebb-phone', 'oebb-compensation', 'sagswien',
    ]);
  });

  it('helpers', () => {
    expect(mapsUrl('Praterstern')).toBe('https://www.google.com/maps/search/?api=1&query=Praterstern%20Wien');
    expect(mapsUrl('A&B?=#')).toBe('https://www.google.com/maps/search/?api=1&query=A%26B%3F%3D%23%20Wien');
    expect(osmNoteUrl(48.2, 16.3)).toBe('https://www.openstreetmap.org/note/new#map=18/48.20000/16.30000');
  });

  it('every address is one of the brief’s list, and what was typed never goes into one', () => {
    const fixed = new Set([WL_CONFIRM, WL_FEEDBACK, WL_PHONE, OEBB_SERVICE, OEBB_PHONE, OEBB_COMPENSATION, SAGS_STORE, SAGS_APP]);
    const note = 'Geheim 4711: Zug blieb stehen';
    const cases: [ReportDraft, IncidentJson | null][] = [
      [draftFrom(line31(), {}, DEFAULT_NOW), line31()],
      [draftFrom(lift(), {}, DEFAULT_NOW), lift()],
      [draftFrom(him7(), STATIONS, DEFAULT_NOW), him7()],
      [draftFrom(null, {}, DEFAULT_NOW), null],
    ];
    for (const [base, i] of cases) {
      for (const kind of ['DELAY', 'CONFIRMATION', 'FACILITY'] as const) {
        const d: ReportDraft = { ...base, kind, note, direction: 'Richtung Geheimgasse' };
        const text = composeReport(d, i);
        for (const platform of ['android', 'other'] as const) {
          for (const c of channelsFor(d, i, STATIONS, platform)) {
            const known = fixed.has(c.href) || c.href.startsWith('https://www.google.com/maps/search/?api=1&query=')
              || c.href.startsWith('https://www.openstreetmap.org/note/new#map=18/');
            expect(known, c.id).toBe(true);
            for (const secret of [note, encodeURIComponent(note), 'Geheim', 'Geheimgasse', text, encodeURIComponent(text)]) {
              expect(c.href.includes(secret), `${c.id} carries typed text`).toBe(false);
            }
          }
        }
      }
    }
  });
});

describe('nothing is submitted', () => {
  it('no form element and no request under web/src/report', () => {
    const words = [['<', 'form'], ['fe', 'tch'], ['XMLHttp', 'Request'], ['send', 'Beacon'], ['Web', 'Socket']].map(([a, b]) => a + b);
    const files = fs.readdirSync(HERE).filter((f) => f.endsWith('.ts') && !f.endsWith('.test.ts'));
    expect(files.sort()).toEqual(['channels.ts', 'compose.ts']);
    const view = path.join(HERE, '..', 'views', 'report.ts');
    for (const f of [...files.map((x) => path.join(HERE, x)), view]) {
      const src = fs.readFileSync(f, 'utf8');
      for (const w of words) expect(src.includes(w), `${path.basename(f)} contains ${w}`).toBe(false);
      expect(/h\(\s*['"]form['"]/.test(src), `${path.basename(f)} builds a form`).toBe(false);
    }
  });
});
