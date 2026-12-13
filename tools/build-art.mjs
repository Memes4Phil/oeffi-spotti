// Packs the text art in art/<style>/ into one JSON file per piece for the app (and later the site).
// Usage: node tools/build-art.mjs           checks the sources and writes the packed files
//        node tools/build-art.mjs --check   checks the sources and that the packed files are up to date; writes nothing
//
// Source per piece: <piece>.txt (the drawing), <piece>.mask.txt (one palette key per drawn cell),
// <piece>.json (palette: background and, per key, a two-colour gradient with a direction; optionally a label slot).
// Output: android/app/src/main/assets/art/<style>-<piece>.json and an index.json listing them.
// Nothing is written when a source has a problem.
//
// Label slot ("slot" in <piece>.json, packed as it is): a line name that the art draws into a vehicle ("49" on the
// tram) is declared as a slot, so that the app can show the incident's own line there or leave it blank, and never
// shows a different line. Every drawn line name must be a slot, also in a decorative piece; the app's unit tests
// check the packed files for undeclared ones.
//   row, col   first cell of the slot, counted from 0 (row 0 = first line of the .txt, col 0 = first character)
//   width      number of cells
//   drawn      the label the drawing shows: it must stand there exactly, centred (left margin = floor((width - length) / 2)),
//              every other cell of the slot a space
//   textKey    palette key of the label's cells; the mask must have it under the drawn label
//   blank      the character that fills every cell of the slot when no label is shown (the surrounding body),
//   blankKey   and its palette key (" " when blank is a space)
import { readFileSync, writeFileSync, mkdirSync, readdirSync, existsSync, statSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const srcRoot = join(root, 'art');
const outDir = join(root, 'android', 'app', 'src', 'main', 'assets', 'art');
const PIECES = ['logo', 'bim', 'ubahn', 'sbahn', 'badner', 'allclear'];
const SLOT_FIELDS = ['row', 'col', 'width', 'drawn', 'textKey', 'blank', 'blankKey'];
const checkOnly = process.argv.slice(2).includes('--check');

const rowsOf = (file) => readFileSync(file, 'utf8').replace(/\r/g, '').replace(/\n+$/, '').split('\n');
const len = (text) => Array.from(text).length;
const pad = (line, n) => line + ' '.repeat(n - len(line));
// Characters a label may use; the same rule as ArtLabels.fits in the app.
const LABEL_CHAR = /^[\p{L}\p{N} -]$/u;

const index = [];
const outputs = new Map(); // file name -> content
let problems = 0;

/** Checks a slot against the drawing and returns its packed form, or null after reporting the problems. */
function packSlot(where, slot, art, mask, cols, keys) {
  const before = problems;
  const bad = (message) => { console.error(`${where}: slot ${message}`); problems++; };
  const unknown = Object.keys(slot).filter((k) => !SLOT_FIELDS.includes(k));
  if (unknown.length) bad(`has unknown field(s) ${unknown.join(', ')}`);
  const { row, col, width, drawn, textKey, blank, blankKey } = slot;
  if (![row, col, width].every(Number.isInteger) || row < 0 || row >= art.length || col < 0 || width < 1 || col + width > cols) {
    bad(`row ${row}, col ${col}, width ${width} lies outside the drawing (${cols} x ${art.length})`);
    return null;
  }
  const text = typeof drawn === 'string' ? Array.from(drawn) : [];
  if (text.length === 0 || text.length > width || drawn.trim() !== drawn || !text.every((ch) => LABEL_CHAR.test(ch))) {
    bad(`drawn must be 1 to ${width} letters, digits, inner spaces or hyphens, found ${JSON.stringify(drawn)}`);
  }
  if (typeof textKey !== 'string' || len(textKey) !== 1 || textKey === ' ' || !(textKey in keys)) bad(`textKey ${JSON.stringify(textKey)} is not a palette key`);
  if (typeof blank !== 'string' || len(blank) !== 1) bad(`blank must be one character, found ${JSON.stringify(blank)}`);
  else if (blank === ' ' ? blankKey !== ' ' : typeof blankKey !== 'string' || len(blankKey) !== 1 || !(blankKey in keys)) {
    bad(`blankKey ${JSON.stringify(blankKey)} must be a palette key (" " for a space)`);
  }
  if (problems > before) return null;
  const left = Math.floor((width - text.length) / 2);
  const want = ' '.repeat(left) + drawn + ' '.repeat(width - left - text.length);
  const have = Array.from(pad(art[row], cols)).slice(col, col + width).join('');
  if (have !== want) bad(`expects ${JSON.stringify(want)} on line ${row + 1}, characters ${col + 1} to ${col + width}; the drawing has ${JSON.stringify(have)}`);
  const under = Array.from(pad(mask[row] ?? '', cols)).slice(col + left, col + left + text.length).join('');
  if (under !== textKey.repeat(text.length)) bad(`label cells need key "${textKey}" in the mask, found ${JSON.stringify(under)}`);
  return problems > before ? null : { row, col, width, drawn, textKey, blank, blankKey };
}

for (const style of readdirSync(srcRoot).filter((n) => statSync(join(srcRoot, n)).isDirectory()).sort()) {
  for (const piece of PIECES) {
    const base = join(srcRoot, style, piece);
    if (!existsSync(`${base}.txt`)) { console.error(`missing ${style}/${piece}.txt`); problems++; continue; }
    const art = rowsOf(`${base}.txt`);
    const mask = rowsOf(`${base}.mask.txt`);
    const palette = JSON.parse(readFileSync(`${base}.json`, 'utf8'));
    const cols = Math.max(...art.map(len));
    if (mask.length !== art.length) { console.error(`${style}/${piece}: mask and drawing differ in rows`); problems++; continue; }
    // Every drawn cell needs a key that exists in the palette.
    for (let r = 0; r < art.length; r++) {
      const a = Array.from(art[r]); const m = Array.from(mask[r] ?? '');
      for (let c = 0; c < a.length; c++) {
        if (a[c] === ' ') continue;
        const key = m[c] ?? ' ';
        if (key === ' ' || !(key in palette.keys)) { console.error(`${style}/${piece}: row ${r + 1} col ${c + 1} has no usable colour key`); problems++; }
      }
    }
    const keys = {};
    for (const [k, v] of Object.entries(palette.keys)) keys[k] = { from: v.from, to: v.to, dir: v.dir };
    const packed = {
      style,
      piece,
      cols,
      rows: art.length,
      background: palette.background,
      art: art.map((l) => pad(l, cols)),
      mask: mask.map((l) => pad(l, cols)),
      keys,
    };
    // Pieces without a slot keep the earlier format exactly.
    if (palette.slot !== undefined) {
      const slot = packSlot(`${style}/${piece}`, palette.slot ?? {}, art, mask, cols, palette.keys);
      if (slot) packed.slot = slot;
    }
    const name = `${style}-${piece}.json`;
    outputs.set(name, JSON.stringify(packed) + '\n');
    index.push({ style, piece, file: name, cols, rows: art.length });
  }
}
outputs.set('index.json', JSON.stringify(index, null, 2) + '\n');

if (problems) {
  console.error(`${problems} problem(s); nothing written`);
  process.exit(1);
}
if (checkOnly) {
  let stale = 0;
  for (const [name, content] of outputs) {
    const file = join(outDir, name);
    if (!existsSync(file) || readFileSync(file, 'utf8').replace(/\r\n/g, '\n') !== content) { console.error(`stale: ${name}`); stale++; }
  }
  const extra = existsSync(outDir) ? readdirSync(outDir).filter((n) => n.endsWith('.json') && !outputs.has(n)) : [];
  for (const name of extra) { console.error(`not packed from a source: ${name}`); stale++; }
  if (stale) { console.error(`${stale} packed file(s) out of date; run node tools/build-art.mjs`); process.exit(1); }
  console.log(`${index.length} piece(s) checked, packed files up to date`);
} else {
  mkdirSync(outDir, { recursive: true });
  for (const [name, content] of outputs) writeFileSync(join(outDir, name), content, 'utf8');
  console.log(`${index.length} piece(s) packed into ${outDir}`);
}
