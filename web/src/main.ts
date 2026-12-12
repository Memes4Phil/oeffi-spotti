import './style.css';
import { checkOebbConfig, checkOebbGate, checkSnapshot } from './checks';
import { formatAge, formatReport, type RunReport } from './format';
import { lang, setLang, t } from './i18n';

const DEFAULT_SNAPSHOT_URL =
  'https://raw.githubusercontent.com/Memes4Phil/oeffi-spotti/main/fixtures/phase0/sample-snapshot.json';
// Rate-limit state, not a setting: when the checks last ran, so that a reload or a second tab keeps the distance.
const LAST_RUN_KEY = 'oeffiSpotti.phase0.lastRunAt';
const MIN_INTERVAL_MS = 60_000;

function el<T extends HTMLElement = HTMLElement>(id: string): T {
  const e = document.getElementById(id);
  if (!e) throw new Error(`#${id} missing`);
  return e as T;
}

const urlInput = el<HTMLInputElement>('snapshot-url');
const runBtn = el<HTMLButtonElement>('run');
const report = el<HTMLTextAreaElement>('report');
const copyStatus = el('copy-status');

urlInput.value = DEFAULT_SNAPSHOT_URL;

let running = false;
let last: RunReport | null = null;

function readLastRun(): number {
  try {
    const n = Number(localStorage.getItem(LAST_RUN_KEY));
    return Number.isFinite(n) ? n : 0;
  } catch {
    return 0;
  }
}

let lastRunAt = readLastRun();

function stampRun(): void {
  lastRunAt = Date.now();
  try {
    localStorage.setItem(LAST_RUN_KEY, String(lastRunAt));
  } catch {
    /* ignore */
  }
}

function remainingSeconds(): number {
  // Another tab may have run the checks since this one read the stamp.
  const left = Math.max(lastRunAt, readLastRun()) + MIN_INTERVAL_MS - Date.now();
  // A clock set backwards would otherwise lock the button for a long time.
  if (left > MIN_INTERVAL_MS) return 0;
  return left > 0 ? Math.ceil(left / 1000) : 0;
}

function updateButton(): void {
  const s = t();
  const left = remainingSeconds();
  runBtn.disabled = running || left > 0;
  runBtn.textContent = running ? s.running : left > 0 ? s.wait(left) : s.run;
}

/** Appends "label: value" lines; values are set as text, never as HTML. */
function line(parent: HTMLElement, label: string, value: string, cls?: string): void {
  const row = document.createElement('div');
  row.append(`${label}: `);
  const span = document.createElement('span');
  span.textContent = value;
  if (cls) span.className = cls;
  row.append(span);
  parent.append(row);
}

function note(parent: HTMLElement, text: string): void {
  const p = document.createElement('div');
  p.className = 'note';
  p.textContent = text;
  parent.append(p);
}

const val = (x: string | number | null): string => (x === null ? '-' : String(x));

function render(): void {
  const s = t();
  document.documentElement.lang = lang();
  document.title = s.title;
  el('title').textContent = s.title;
  el('lang').textContent = s.langSwitch;
  el('intro').textContent = s.intro;
  el('snapshot-url-label').textContent = s.snapshotUrl;
  el('c1-title').textContent = s.c1;
  el('c2-title').textContent = s.c2;
  el('c3-title').textContent = s.c3;
  el('report-title').textContent = s.resultBlock;
  el('copy').textContent = s.copy;
  el('attribution-wl').textContent = s.attributionWl;
  el('attribution-oebb').textContent = s.attributionOebb;
  updateButton();

  const c1 = el('c1');
  const c2 = el('c2');
  const c3 = el('c3');
  for (const c of [c1, c2, c3]) c.replaceChildren();

  if (!last) {
    for (const c of [c1, c2, c3]) note(c, s.notRun);
    report.value = '';
    return;
  }

  const { snapshot: r1, config: r2, gate: r3 } = last;
  line(c1, 'Status', r1.ok ? s.ok : s.failed, r1.ok ? 'ok' : 'fail');
  line(c1, s.status, val(r1.status));
  line(c1, s.duration, `${r1.ms} ms`);
  for (const [k, v] of Object.entries(r1.headers)) line(c1, `${s.headers} · ${k}`, v ?? s.notReadable);
  line(c1, s.generatedAt, val(r1.generatedAt));
  line(c1, s.age, r1.ageMs === null ? '-' : formatAge(r1.ageMs));
  if (r1.error) line(c1, s.error, r1.error, 'fail');

  line(c2, 'Status', r2.ok ? s.ok : s.failed, r2.ok ? 'ok' : 'fail');
  line(c2, s.status, val(r2.status));
  line(c2, s.duration, `${r2.ms} ms`);
  line(c2, 'hciVersion', r2.config.hciVersion);
  line(c2, 'hciExt', r2.config.hciExt);
  line(c2, 'aid', r2.config.aid);
  if (r2.error) line(c2, s.error, r2.error, 'fail');
  note(c2, r2.fromRecorded ? s.fallback : s.fromLive);

  line(c3, 'Status', r3.ok ? s.ok : s.failed, r3.ok ? 'ok' : 'fail');
  line(c3, s.status, val(r3.status));
  line(c3, s.duration, `${r3.ms} ms`);
  line(c3, s.errField, val(r3.err));
  line(c3, s.svcErr, val(r3.svcErr));
  line(c3, s.serverTime, val(r3.serverDateTime));
  if (r3.error) line(c3, s.error, r3.error, 'fail');

  report.value = formatReport(last);
}

async function runChecks(): Promise<void> {
  if (running || remainingSeconds() > 0) return;
  running = true;
  stampRun();
  copyStatus.textContent = '';
  updateButton();
  try {
    const url = urlInput.value.trim() || DEFAULT_SNAPSHOT_URL;
    const snapshot = await checkSnapshot(url);
    const config = await checkOebbConfig();
    const gate = await checkOebbGate(config.config);
    last = {
      time: new Date(),
      origin: location.origin,
      userAgent: navigator.userAgent,
      snapshot,
      config,
      gate,
    };
  } finally {
    // The ÖBB calls leave up to 30 s after the click, so the minute is counted again from the end of the run.
    stampRun();
    running = false;
    render();
  }
}

runBtn.addEventListener('click', () => void runChecks());

el('lang').addEventListener('click', () => {
  setLang(lang() === 'de' ? 'en' : 'de');
  render();
});

el('copy').addEventListener('click', async () => {
  if (!report.value) return;
  try {
    await navigator.clipboard.writeText(report.value);
  } catch {
    report.select();
    document.execCommand('copy');
  }
  copyStatus.textContent = t().copied;
});

setInterval(updateButton, 1000);
render();
