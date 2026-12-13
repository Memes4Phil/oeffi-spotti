// Draws the site's install icons from the app's packed art (website.md 5.13, 9.3). Plain Node, no dependencies:
// the PNG files are written with node:zlib.
//
// The icon is the radar mark of `blocks-logo` (its drawn columns left of the first empty column; the wordmark
// "ÖFFI-SPOTTI" would be a thin unreadable strip at 192 px). Block characters only, coloured by the gradient rule of
// the app's ArtRender (the gradient boxes of the whole piece), on the art background #0b0f14, with the app's glow:
// a copy blurred like ArtView's BlurEffect of 0.9 cells, drawn at 55 % under the art. Rectangle edges are rounded to
// whole pixels one by one, so blocks meet without seams.
//
//   node tools/build-icons.mjs            writes web/public/icons/icon-192.png, icon-512.png, maskable-512.png
//
// The maskable icon keeps the art inside the safe zone: the circle of 40 % of the size around the centre.
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath, pathToFileURL } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
export const ART_FILE = path.join(ROOT, 'android', 'app', 'src', 'main', 'assets', 'art', 'blocks-logo.json');
export const OUT_DIR = path.join(ROOT, 'web', 'public', 'icons');
export const BACKGROUND = '#0b0f14';

/** U+2588 full, U+2580 upper half, U+2584 lower half, U+258C left half, U+2590 right half; shades U+2591 to U+2593. */
const BLOCKS = new Map([
  [0x2588, [0, 0, 1, 2, 1]],
  [0x2580, [0, 0, 1, 1, 1]],
  [0x2584, [0, 1, 1, 1, 1]],
  [0x258c, [0, 0, 0.5, 2, 1]],
  [0x2590, [0.5, 0, 0.5, 2, 1]],
  [0x2591, [0, 0, 1, 2, 0.25]],
  [0x2592, [0, 0, 1, 2, 0.5]],
  [0x2593, [0, 0, 1, 2, 0.75]],
]);
const SPACE = 0x20;

const rgbOf = (hex) => parseInt(hex.replace(/^#/, '').slice(0, 6), 16);
const points = (s) => Array.from(s, (ch) => ch.codePointAt(0));

/** Linear mix of two 0xRRGGBB colours, each channel rounded half up (ArtRender.mix). */
export function mix(from, to, t) {
  let out = 0;
  for (const shift of [16, 8, 0]) {
    const a = (from >> shift) & 0xff;
    const b = (to >> shift) & 0xff;
    out |= Math.min(255, Math.max(0, Math.round(a + (b - a) * t))) << shift;
  }
  return out;
}

/** The drawing and keys as padded code point rows, and the colour of every drawn cell (ArtRender.cellColours). */
export function readPiece(json) {
  const pad = (pts) => Array.from({ length: json.cols }, (_, c) => pts[c] ?? SPACE);
  const cells = json.art.map((row) => pad(points(row)));
  const keyCells = Array.from({ length: json.rows }, (_, r) => pad(points(json.mask[r] ?? '')));
  const boxes = new Map();
  for (let r = 0; r < json.rows; r++) {
    for (let c = 0; c < json.cols; c++) {
      if (cells[r][c] === SPACE) continue;
      const k = keyCells[r][c];
      const b = boxes.get(k);
      if (!b) boxes.set(k, [r, r, c, c]);
      else {
        b[0] = Math.min(b[0], r); b[1] = Math.max(b[1], r); b[2] = Math.min(b[2], c); b[3] = Math.max(b[3], c);
      }
    }
  }
  const clamp = (v) => Math.min(1, Math.max(0, v));
  const colours = cells.map((row, r) => row.map((cp, c) => {
    if (cp === SPACE) return null;
    const k = keyCells[r][c];
    const g = Object.hasOwn(json.keys, String.fromCodePoint(k)) ? json.keys[String.fromCodePoint(k)] : null;
    if (!g) return 0x9aa7b4;
    const b = boxes.get(k);
    const th = b[3] > b[2] ? clamp((c - b[2]) / (b[3] - b[2])) : 0;
    const tv = b[1] > b[0] ? clamp((r - b[0]) / (b[1] - b[0])) : 0;
    const t = g.dir === 'v' ? tv : g.dir === 'd' ? (th + tv) / 2 : th;
    return mix(rgbOf(g.from), rgbOf(g.to), t);
  }));
  return { cols: json.cols, rows: json.rows, background: json.background, cells, colours };
}

/** The radar mark: the drawn columns from the first drawn one up to the first column that is empty in every row. */
export function markColumns(piece) {
  const empty = (c) => piece.cells.every((row) => row[c] === SPACE);
  let from = 0;
  while (from < piece.cols && empty(from)) from++;
  let to = from;
  while (to < piece.cols && !empty(to)) to++;
  return [from, to];
}

/**
 * Where the mark goes in an icon of [size] pixels: [u] pixels per cell width (a cell is u wide and 2u tall), the
 * top-left corner, and the mark's size. Plain icons leave a margin of 10 % on each side; the maskable icon keeps
 * the whole mark inside the safe circle (radius 40 % of the size).
 */
export function iconLayout(size, maskable, cols, rows) {
  const wUnits = cols;
  const hUnits = 2 * rows;
  const u = maskable
    ? Math.floor((0.4 * size) / (Math.hypot(wUnits, hUnits) / 2))
    : Math.floor((0.8 * size) / Math.max(wUnits, hUnits));
  const w = u * wUnits;
  const h = u * hUnits;
  return { u, x: Math.floor((size - w) / 2), y: Math.floor((size - h) / 2), w, h };
}

/** Separable Gaussian blur of a premultiplied RGBA float layer, by three box blurs; outside the layer is transparent. */
function blur(layer, size, sigma) {
  const n = 3;
  const ideal = Math.sqrt((12 * sigma * sigma) / n + 1);
  let wl = Math.floor(ideal);
  if (wl % 2 === 0) wl--;
  const m = Math.round((12 * sigma * sigma - n * wl * wl - 4 * n * wl - 3 * n) / (-4 * wl - 4));
  const radii = Array.from({ length: n }, (_, i) => ((i < m ? wl : wl + 2) - 1) / 2);
  // Work on copies: the passes swap buffers, and the crisp layer is still needed on top.
  let src = Float64Array.from(layer);
  let dst = new Float64Array(layer.length);
  const pass = (r, horizontal) => {
    const span = 2 * r + 1;
    for (let line = 0; line < size; line++) {
      for (let ch = 0; ch < 4; ch++) {
        const at = (i) => (horizontal ? (line * size + i) * 4 + ch : (i * size + line) * 4 + ch);
        let acc = 0;
        for (let i = -r; i <= r; i++) if (i >= 0 && i < size) acc += src[at(i)];
        for (let i = 0; i < size; i++) {
          dst[at(i)] = acc / span;
          const out = i - r;
          const inn = i + r + 1;
          if (out >= 0) acc -= src[at(out)];
          if (inn < size) acc += src[at(inn)];
        }
      }
    }
    [src, dst] = [dst, src];
  };
  for (const r of radii) {
    pass(r, true);
    pass(r, false);
  }
  return src;
}

/** The icon as RGBA bytes, [size] x [size]. */
export function renderIcon(json, size, { maskable = false, glow = true } = {}) {
  const piece = readPiece(json);
  const [from, to] = markColumns(piece);
  const cols = to - from;
  const g = iconLayout(size, maskable, cols, piece.rows);
  // The art on a transparent layer, premultiplied, channels 0..1.
  const layer = new Float64Array(size * size * 4);
  for (let r = 0; r < piece.rows; r++) {
    for (let c = from; c < to; c++) {
      const block = BLOCKS.get(piece.cells[r][c]);
      if (!block) continue; // block characters only
      const [bx, by, bw, bh, alpha] = block;
      const rgb = piece.colours[r][c];
      const x = g.x + (c - from) * g.u;
      const y = g.y + 2 * r * g.u;
      const l = Math.round(x + bx * g.u);
      const t = Math.round(y + by * g.u);
      const rr = Math.round(x + (bx + bw) * g.u);
      const b = Math.round(y + (by + bh) * g.u);
      const cr = ((rgb >> 16) & 0xff) / 255;
      const cg = ((rgb >> 8) & 0xff) / 255;
      const cb = (rgb & 0xff) / 255;
      for (let py = t; py < b; py++) {
        for (let px = l; px < rr; px++) {
          const i = (py * size + px) * 4;
          // Source over: shades lie over what is already there.
          const keep = 1 - alpha;
          layer[i] = cr * alpha + layer[i] * keep;
          layer[i + 1] = cg * alpha + layer[i + 1] * keep;
          layer[i + 2] = cb * alpha + layer[i + 2] * keep;
          layer[i + 3] = alpha + layer[i + 3] * keep;
        }
      }
    }
  }
  const bg = rgbOf(piece.background || BACKGROUND);
  const out = new Float64Array(size * size * 3);
  for (let i = 0, j = 0; i < out.length; i += 3, j++) {
    out[i] = ((bg >> 16) & 0xff) / 255;
    out[i + 1] = ((bg >> 8) & 0xff) / 255;
    out[i + 2] = (bg & 0xff) / 255;
  }
  const over = (src, opacity) => {
    for (let i = 0, k = 0; k < src.length; i += 3, k += 4) {
      const a = src[k + 3] * opacity;
      if (a <= 0) continue;
      out[i] = src[k] * opacity + out[i] * (1 - a);
      out[i + 1] = src[k + 1] * opacity + out[i + 1] * (1 - a);
      out[i + 2] = src[k + 2] * opacity + out[i + 2] * (1 - a);
    }
  };
  if (glow) over(blur(layer, size, 0.57735 * 0.9 * g.u + 0.5), 0.55);
  over(layer, 1);
  const rgba = new Uint8Array(size * size * 4);
  for (let i = 0, k = 0; i < out.length; i += 3, k += 4) {
    rgba[k] = Math.round(Math.min(1, out[i]) * 255);
    rgba[k + 1] = Math.round(Math.min(1, out[i + 1]) * 255);
    rgba[k + 2] = Math.round(Math.min(1, out[i + 2]) * 255);
    rgba[k + 3] = 255;
  }
  return rgba;
}

// ---------- PNG ----------

const CRC_TABLE = Array.from({ length: 256 }, (_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  return c >>> 0;
});

export function crc32(bytes) {
  let c = 0xffffffff;
  for (const b of bytes) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(data.length, 0);
  head.write(type, 4, 'latin1');
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([head.subarray(4), data])), 0);
  return Buffer.concat([head, data, crc]);
}

/** An 8-bit RGBA PNG of [rgba] (width x height x 4 bytes), each row with filter 0. */
export function encodePng(width, height, rgba) {
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;
  const raw = Buffer.alloc((width * 4 + 1) * height);
  for (let y = 0; y < height; y++) {
    raw[y * (width * 4 + 1)] = 0;
    Buffer.from(rgba.buffer, rgba.byteOffset + y * width * 4, width * 4).copy(raw, y * (width * 4 + 1) + 1);
  }
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', ihdr),
    chunk('IDAT', zlib.deflateSync(raw, { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ]);
}

/** The three icons of the manifest. */
export const ICONS = [
  { file: 'icon-192.png', size: 192, maskable: false },
  { file: 'icon-512.png', size: 512, maskable: false },
  { file: 'maskable-512.png', size: 512, maskable: true },
];

export function main(outDir = OUT_DIR) {
  const json = JSON.parse(fs.readFileSync(ART_FILE, 'utf8'));
  fs.mkdirSync(outDir, { recursive: true });
  for (const icon of ICONS) {
    const png = encodePng(icon.size, icon.size, renderIcon(json, icon.size, icon));
    fs.writeFileSync(path.join(outDir, icon.file), png);
    console.log(`${path.relative(ROOT, path.join(outDir, icon.file))}  ${icon.size}x${icon.size}  ${png.length} bytes`);
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) main();
