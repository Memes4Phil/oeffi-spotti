// Packs the recorded station lists into two small text files for the app's departures screen.
// Usage: node tools/build-stops.mjs           checks the recordings, writes the packed files, lists what was left out
//        node tools/build-stops.mjs --check   checks the recordings and that the packed files are up to date; writes nothing
//
// Source: one recording in fixtures/raw (RECORDING below); for newer lists record again and change the name.
//   wl/02-haltestellen.csv  the Wiener Linien stations
//   wl/03-haltepunkte.csv   their platforms
//   city/05-bahnhoefe.csv   the train stations with the lines that stop there
// Output: android/app/src/main/assets/stops/stations.txt, sorted by number, one station per line:
//           diva;latitude;longitude;name;platforms[;another name it is known by]...
//         platforms are separated by commas, each "StopID north east": the steps from the station's position in
//         units of 0.00001 degrees. A platform that is no place to board at has only its StopID.
//         android/app/src/main/assets/stops/trains.txt, sorted by name, one train station per line:
//           latitude;longitude;name
//         Positions have five decimals, about one metre.
// Nothing is written when a source has a problem.
//
// Stations: left out without a platform (nothing leaves there) and without a usable position. A station whose own
// position is far outside the area gets the mean position of its platforms.
// Platforms: every StopID of a kept station is kept, because disruptions name them. The position is left out when it is
// missing, when it lies more than REACH metres from the station (then it is wrong, some are kilometres away), and where
// vehicles only wait or let people off (NOT_BOARDING).
// Names: a station outside Vienna gets its municipality, unless the name has it already: "SCS (Vösendorf)". Two
// stations of one name in the same place are told apart by how they lie to each other: "Märzstraße (Ost)".
// Other names, only for the search: those in ALSO, and the name of a train station on the nearest station beside it
// when none there has that name ("Penzing" finds Diesterweggasse).
// Train stations: only places where one of the trains in TRAIN stops. Bus terminals, replacement buses (SV, E80), the
// airport train alone (CAT) and the car loading of the night trains (NJ) do not count.
import { readFileSync, writeFileSync, mkdirSync, readdirSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const RECORDING = '20261216T2255';
const srcDir = join(root, 'fixtures', 'raw', RECORDING);
const outDir = join(root, 'android', 'app', 'src', 'main', 'assets', 'stops');
const checkOnly = process.argv.slice(2).includes('--check');

// Vienna and the places around it that the lines reach. A position outside is an error in the source.
const AREA = { south: 47.9, north: 48.5, west: 16.0, east: 16.8 };
const TRAIN = /^(S|R|REX|CJX|IC)\d+$/;
// S-Bahn stations the city's list does not have, with the Wiener Linien station at the same place.
const MORE_TRAINS = [{ name: 'Quartier Belvedere', diva: 60201346 }];
// Names people use that the station's own name does not have. Each must stand in the name of one of its platforms.
const ALSO = { 60200743: 'Wien Mitte', 60201349: 'Südtiroler Platz' };
const REACH = 500;
const NOT_BOARDING = /Abstellplatz|Wartegleis|Ausstieg/;
// Up to this many metres from a train station to the nearest platform of a station the two are one place.
const BESIDE = 250;

let problems = 0;
const bad = (message) => { console.error(message); problems++; };

/** The rows of a recorded CSV file as objects. A changed header or a row with other columns is a problem. */
function table(file, columns) {
  const [head, ...lines] = readFileSync(join(srcDir, file), 'utf8').replace(/\r/g, '').replace(/\n+$/, '').split('\n');
  if (head !== columns.join(';')) { bad(`${file}: unexpected columns ${head}`); return []; }
  return lines.map((line, i) => {
    const cells = line.split(';');
    if (cells.length !== columns.length || line.includes('"')) bad(`${file}: line ${i + 2} is not ${columns.length} plain columns`);
    return Object.fromEntries(columns.map((c, n) => [c, (cells[n] ?? '').trim()]));
  });
}

/** The position, or null when it is missing (the source writes zeros) or outside the area. */
function position(lat, lon) {
  const at = { lat: Number(lat), lon: Number(lon) };
  return at.lat >= AREA.south && at.lat <= AREA.north && at.lon >= AREA.west && at.lon <= AREA.east ? at : null;
}

const mean = (numbers) => numbers.reduce((a, b) => a + b, 0) / numbers.length;
const northward = (a, b) => (b.lat - a.lat) * 111195;
const eastward = (a, b) => (b.lon - a.lon) * 111195 * Math.cos(((a.lat + b.lat) / 2) * Math.PI / 180);
const metres = (a, b) => Math.round(Math.hypot(northward(a, b), eastward(a, b)));
const byText = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const spot = (at) => `${at.lat.toFixed(5)};${at.lon.toFixed(5)}`;
const grid = (degrees) => Math.round(degrees.toFixed(5) * 1e5); // the same rounding, in whole steps

/** The entries that share a key, as a map from the key to the list. */
function groups(list, keyOf) {
  const out = new Map();
  for (const entry of list) out.set(keyOf(entry), [...(out.get(keyOf(entry)) ?? []), entry]);
  return out;
}

const notes = new Map(); // what happened -> names
const note = (what, name) => notes.set(what, [...(notes.get(what) ?? []), name]);

// ---------- stations ----------

const platforms = groups(
  table('wl/03-haltepunkte.csv', ['StopID', 'DIVA', 'StopText', 'Municipality', 'MunicipalityID', 'Longitude', 'Latitude']),
  (p) => p.DIVA,
);
const stations = [];
for (const row of table('wl/02-haltestellen.csv', ['DIVA', 'PlatformText', 'Municipality', 'MunicipalityID', 'Longitude', 'Latitude'])) {
  const { DIVA: diva, PlatformText: source, Municipality: town } = row;
  if (!/^[1-9]\d{7}$/.test(diva) || !source) { bad(`station without a number or a name: ${JSON.stringify(row)}`); continue; }
  const own = platforms.get(diva) ?? [];
  if (own.length === 0) { note('station left out, no platform', source); continue; }
  const stops = own.map((p) => ({ id: Number(p.StopID), text: p.StopText, at: position(p.Latitude, p.Longitude) }));
  if (!stops.every((p) => Number.isInteger(p.id) && p.id > 0)) bad(`${source}: a platform has no number`);
  let at = position(row.Latitude, row.Longitude);
  if (!at) {
    const spots = stops.map((p) => p.at).filter(Boolean);
    if (spots.length === 0) { note('station left out, no usable position', source); continue; }
    at = { lat: mean(spots.map((s) => s.lat)), lon: mean(spots.map((s) => s.lon)) };
    if (spots.some((s) => metres(at, s) > REACH)) bad(`${source}: its position is wrong and its platforms do not agree on one`);
    note('station kept, its position is wrong, the mean of its platforms is used', source);
  }
  for (const p of stops) {
    if (!p.at) { note('platform kept without a position, it has none', `${p.id} ${source}`); continue; }
    if (metres(at, p.at) > REACH) note('platform kept without its position, too far from the station', `${p.id} ${source}, ${metres(at, p.at)} m`);
    else if (NOT_BOARDING.test(p.text)) note('platform kept without its position, nobody boards there', `${p.id} ${p.text}`);
    else continue;
    p.at = null;
  }
  const named = town === 'Wien' || source.includes(town.replace(/ bei Wien$/, ''));
  const also = ALSO[diva];
  if (also && !stops.some((p) => p.text.includes(also))) bad(`${source}: no platform is called ${also}`);
  stops.sort((a, b) => a.id - b.id);
  stations.push({ diva, at, name: named ? source : `${source} (${town})`, stops, others: also ? [also] : [] });
}
for (const diva of Object.keys(ALSO)) if (!stations.some((s) => s.diva === diva)) bad(`no station ${diva} for "${ALSO[diva]}"`);

for (const [name, twins] of groups(stations, (s) => s.name)) {
  if (twins.length === 1) continue;
  if (twins.length > 2) { bad(`${twins.length} stations are called ${name}: ${twins.map((s) => s.diva).join(', ')}`); continue; }
  const [a, b] = twins;
  const north = northward(a.at, b.at);
  const east = eastward(a.at, b.at);
  const [sideA, sideB] = Math.abs(north) > Math.abs(east)
    ? (north > 0 ? ['Süd', 'Nord'] : ['Nord', 'Süd'])
    : (east > 0 ? ['West', 'Ost'] : ['Ost', 'West']);
  a.name = `${name} (${sideA})`;
  b.name = `${name} (${sideB})`;
  note('two stations of one name, told apart by their side', name);
}
for (const [name, same] of groups(stations, (s) => s.name)) if (same.length > 1) bad(`${same.length} stations are called ${name}`);
for (const [diva, same] of groups(stations, (s) => s.diva)) if (same.length > 1) bad(`${same.length} stations have the number ${diva}`);
for (const [id, same] of groups(stations.flatMap((s) => s.stops), (p) => p.id)) if (same.length > 1) bad(`${same.length} platforms have the number ${id}`);
stations.sort((a, b) => byText(a.diva, b.diva));

// ---------- train stations ----------

const trains = [];
for (const { name, lon, lat, lines } of table('city/05-bahnhoefe.csv', ['name', 'lon', 'lat', 'lines'])) {
  if (!name) { bad('train station without a name'); continue; }
  if (!lines.split(',').some((line) => TRAIN.test(line))) { note('train station left out, no train of a kind that counts', `${name} [${lines}]`); continue; }
  const at = position(lat, lon);
  if (!at) { note('train station left out, no usable position', name); continue; }
  trains.push({ name, at });
}
for (const { name, diva } of MORE_TRAINS) {
  const station = stations.find((s) => s.diva === String(diva) || s.diva === diva);
  if (station) trains.push({ name, at: station.at });
  else bad(`no station ${diva} for the train station ${name}`);
}
for (const [name, same] of groups(trains, (t) => t.name)) if (same.length > 1) bad(`${same.length} train stations are called ${name}`);
trains.sort((a, b) => byText(a.name, b.name));

/** A name as the search compares it, as far as the two lists differ. */
const plain = (name) => name.replace(/^Bhf\. /, '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
/** Metres to the nearest platform of a station, or to the station where none has a position. */
const distance = (at, station) => {
  const spots = station.stops.map((p) => p.at).filter(Boolean);
  return Math.min(...(spots.length ? spots : [station.at]).map((s) => metres(at, s)));
};
for (const { name, at } of trains) {
  const beside = stations.map((s) => ({ s, m: distance(at, s) })).filter(({ m }) => m <= BESIDE).sort((a, b) => a.m - b.m);
  if (beside.length === 0 || beside.some(({ s }) => plain(s.name) === plain(name))) continue;
  beside[0].s.others.push(name);
  note('station also found by the name of the train station beside it', `${beside[0].s.name}: ${name}, ${beside[0].m} m`);
}

// ---------- output ----------

const steps = (from, to) => `${grid(to.lat) - grid(from.lat)} ${grid(to.lon) - grid(from.lon)}`;
const platformCell = (s) => s.stops.map((p) => (p.at ? `${p.id} ${steps(s.at, p.at)}` : `${p.id}`)).join(',');
const outputs = new Map([ // file name -> content
  ['stations.txt', stations.map((s) => `${[s.diva, spot(s.at), s.name, platformCell(s), ...s.others].join(';')}\n`).join('')],
  ['trains.txt', trains.map((t) => `${spot(t.at)};${t.name}\n`).join('')],
]);

if (problems) {
  console.error(`${problems} problem(s); nothing written`);
  process.exit(1);
}
const placed = stations.flatMap((s) => s.stops).filter((p) => p.at).length;
const total = `${stations.length} stations with ${stations.flatMap((s) => s.stops).length} platforms (${placed} with a position) and ${trains.length} train stations`;
if (checkOnly) {
  let stale = 0;
  for (const [name, content] of outputs) {
    const file = join(outDir, name);
    if (!existsSync(file) || readFileSync(file, 'utf8').replace(/\r\n/g, '\n') !== content) { console.error(`stale: ${name}`); stale++; }
  }
  const extra = existsSync(outDir) ? readdirSync(outDir).filter((n) => !outputs.has(n)) : [];
  for (const name of extra) { console.error(`not packed from a source: ${name}`); stale++; }
  if (stale) { console.error(`${stale} packed file(s) out of date; run node tools/build-stops.mjs`); process.exit(1); }
  console.log(`${total} checked, packed files up to date`);
} else {
  mkdirSync(outDir, { recursive: true });
  for (const [name, content] of outputs) writeFileSync(join(outDir, name), content, 'utf8');
  for (const [what, names] of notes) console.log(`${what} (${names.length}):\n  ${names.join('\n  ')}`);
  console.log(`${total} packed into ${outDir}`);
}
