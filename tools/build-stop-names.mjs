// Packs the names of the Wiener Linien platforms for the app and the site: messages name their stops only by number.
// Usage: node tools/build-stop-names.mjs           checks the recording and writes the packed file
//        node tools/build-stop-names.mjs --check   checks that the packed file is up to date; writes nothing
//
// Source: wl/03-haltepunkte.csv of one recording in fixtures/raw (RECORDING below), columns StopID and StopText.
// Output: android/app/src/main/assets/stop-names/names.txt, one name per line with all its numbers: name;id,id,id
// The lines are in the order in which names are shown: by letters, without regard to case and umlaut dots.
// The names stay as the source writes them, except for doubled spaces. A platform without a name is left out.
import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const RECORDING = '20261216T2255';
const source = join(root, 'fixtures', 'raw', RECORDING, 'wl', '03-haltepunkte.csv');
const target = join(root, 'android', 'app', 'src', 'main', 'assets', 'stop-names', 'names.txt');

const fail = (text) => { console.error(text); process.exit(1); };
const [head, ...lines] = readFileSync(source, 'utf8').replace(/^\uFEFF/, '').replace(/\r/g, '').trimEnd().split('\n');
if (!head.startsWith('StopID;DIVA;StopText;')) fail(`unexpected columns: ${head}`);

const idsOf = new Map();
const seen = new Set();
let unnamed = 0;
for (const line of lines) {
  const cells = line.split(';');
  const id = Number(cells[0]);
  if (cells.length !== 7 || !/^[0-9]+$/.test(cells[0])) fail(`damaged line: ${line}`);
  if (seen.has(id)) fail(`number twice: ${id}`);
  seen.add(id);
  const name = cells[2].replace(/\s+/g, ' ').trim();
  if (!name) { unnamed++; continue; }
  if (!idsOf.has(name)) idsOf.set(name, []);
  idsOf.get(name).push(id);
}

const sortKey = (name) => name.normalize('NFD').replace(/\p{Mn}/gu, '').replace(/ß/g, 'ss').toLowerCase();
const compare = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const names = [...idsOf.keys()].sort((a, b) => compare(sortKey(a), sortKey(b)) || compare(a, b));
const packed = names.map((name) => `${name};${idsOf.get(name).sort((a, b) => a - b).join(',')}\n`).join('');

if (process.argv.includes('--check')) {
  if (!existsSync(target) || readFileSync(target, 'utf8') !== packed) fail('names.txt is not up to date: run node tools/build-stop-names.mjs');
  console.log(`up to date: ${names.length} names`);
} else {
  mkdirSync(dirname(target), { recursive: true });
  writeFileSync(target, packed);
  console.log(`${names.length} names for ${seen.size - unnamed} platforms, ${unnamed} without a name, ${Buffer.byteLength(packed)} bytes`);
}
