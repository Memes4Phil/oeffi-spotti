export type Lang = 'de' | 'en';

const LANG_KEY = 'oeffiSpotti.lang';

const de = {
  title: 'Öffi-Spotti – Phase-0-Test',
  intro:
    'Diese Seite prüft, ob der Browser die Datenquellen direkt erreicht. Es läuft nichts automatisch: Erst „Checks ausführen“ startet je einen Abruf pro Prüfung.',
  langSwitch: 'English',
  snapshotUrl: 'Snapshot-URL',
  run: 'Checks ausführen',
  wait: (s: number) => `Bitte warten (${s} s)`,
  running: 'Läuft …',
  notRun: 'Noch nicht ausgeführt.',
  c1: '1. Snapshot lesen (raw.githubusercontent.com)',
  c2: '2. ÖBB-Konfiguration',
  c3: '3. ÖBB-Gate (ServerInfo, mit Preflight)',
  ok: 'OK',
  failed: 'Fehlgeschlagen',
  status: 'HTTP-Status',
  duration: 'Dauer',
  error: 'Fehler',
  headers: 'Lesbare Header',
  notReadable: '(fehlt oder nicht lesbar)',
  generatedAt: 'generatedAt',
  age: 'Alter',
  fallback: 'Live-Konfiguration nicht lesbar – es werden die aufgezeichneten Werte vom 12.12.2026 verwendet.',
  fromLive: 'Werte aus der Live-Konfiguration.',
  errField: 'err',
  svcErr: 'svcResL[0].err',
  serverTime: 'Serverdatum und -zeit',
  resultBlock: 'Ergebnis zum Kopieren',
  copy: 'Kopieren',
  copied: 'Kopiert.',
  attributionWl: 'Datenquelle: Stadt Wien – data.wien.gv.at (Wiener Linien, CC BY 4.0)',
  attributionOebb: 'ÖBB-Endpunkt: fahrplan.oebb.at, Quelle: ÖBB. Es werden keine ÖBB-Meldungstexte gespeichert oder angezeigt.',
};

type Strings = typeof de;

const en: Strings = {
  title: 'Öffi-Spotti – phase 0 test',
  intro:
    'This page checks whether the browser can reach the data sources directly. Nothing runs on its own: only "Run checks" starts one request per check.',
  langSwitch: 'Deutsch',
  snapshotUrl: 'Snapshot URL',
  run: 'Run checks',
  wait: (s: number) => `Please wait (${s} s)`,
  running: 'Running …',
  notRun: 'Not run yet.',
  c1: '1. Snapshot read (raw.githubusercontent.com)',
  c2: '2. ÖBB config',
  c3: '3. ÖBB gate (ServerInfo, with preflight)',
  ok: 'OK',
  failed: 'Failed',
  status: 'HTTP status',
  duration: 'Duration',
  error: 'Error',
  headers: 'Readable headers',
  notReadable: '(absent or not readable)',
  generatedAt: 'generatedAt',
  age: 'Age',
  fallback: 'Live config could not be read – using the values recorded on 2026-12-12.',
  fromLive: 'Values from the live config.',
  errField: 'err',
  svcErr: 'svcResL[0].err',
  serverTime: 'Server date and time',
  resultBlock: 'Result to copy',
  copy: 'Copy',
  copied: 'Copied.',
  attributionWl: 'Datenquelle: Stadt Wien – data.wien.gv.at (Wiener Linien, CC BY 4.0)',
  attributionOebb: 'ÖBB endpoint: fahrplan.oebb.at, source: ÖBB. No ÖBB message texts are stored or shown.',
};

const STRINGS: Record<Lang, Strings> = { de, en };

function initialLang(): Lang {
  try {
    const stored = localStorage.getItem(LANG_KEY);
    if (stored === 'de' || stored === 'en') return stored;
  } catch {
    /* localStorage unavailable */
  }
  return navigator.language.toLowerCase().startsWith('de') ? 'de' : 'en';
}

let current: Lang = initialLang();

export function lang(): Lang {
  return current;
}

export function t(): Strings {
  return STRINGS[current];
}

export function setLang(l: Lang): void {
  current = l;
  try {
    localStorage.setItem(LANG_KEY, l);
  } catch {
    /* ignore */
  }
}
