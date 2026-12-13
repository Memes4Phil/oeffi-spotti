// tools/build-icons.mjs: the install icons are the radar mark of blocks-logo, coloured by the same gradient rule as
// the art on the page, in valid PNG files; the maskable icon keeps the mark inside the safe zone.
import zlib from 'node:zlib';
import { describe, expect, it } from 'vitest';
// @ts-expect-error plain JavaScript tool without declarations
import { ICONS, crc32, encodePng, iconLayout, markColumns, readPiece, renderIcon } from '../../../tools/build-icons.mjs';
import { piece } from './pieces';
import { cellColours } from './render';

const logo = piece({ subject: 'logo', style: 'blocks' });
const json = { style: logo.style, piece: logo.piece, cols: logo.cols, rows: logo.rows, background: logo.background, art: logo.art, mask: logo.mask, keys: logo.keys };

interface Png { width: number; height: number; depth: number; colourType: number; pixels: Uint8Array }

/** Reads back an 8-bit RGBA PNG with filter 0 rows, checking every chunk's CRC. */
function readPng(buf: Uint8Array): Png {
  expect(Array.from(buf.subarray(0, 8))).toEqual([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  const view = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  let at = 8;
  let ihdr: DataView | null = null;
  const idat: Uint8Array[] = [];
  const types: string[] = [];
  while (at < buf.length) {
    const len = view.getUint32(at);
    const type = String.fromCharCode(...buf.subarray(at + 4, at + 8));
    const data = buf.subarray(at + 8, at + 8 + len);
    expect(view.getUint32(at + 8 + len), `crc of ${type}`).toBe(crc32(buf.subarray(at + 4, at + 8 + len)));
    types.push(type);
    if (type === 'IHDR') ihdr = new DataView(data.buffer, data.byteOffset, data.byteLength);
    if (type === 'IDAT') idat.push(data);
    at += 12 + len;
  }
  expect(types).toEqual(['IHDR', 'IDAT', 'IEND']);
  const width = ihdr!.getUint32(0);
  const height = ihdr!.getUint32(4);
  const raw = zlib.inflateSync(Buffer.concat(idat));
  expect(raw.length).toBe((width * 4 + 1) * height);
  const pixels = new Uint8Array(width * height * 4);
  for (let y = 0; y < height; y++) {
    expect(raw[y * (width * 4 + 1)]).toBe(0);
    pixels.set(raw.subarray(y * (width * 4 + 1) + 1, (y + 1) * (width * 4 + 1)), y * width * 4);
  }
  return { width, height, depth: ihdr!.getUint8(8), colourType: ihdr!.getUint8(9), pixels };
}

const hex = (px: Uint8Array, size: number, x: number, y: number): string => {
  const i = (y * size + x) * 4;
  return '#' + [px[i]!, px[i + 1]!, px[i + 2]!].map((v) => v.toString(16).padStart(2, '0')).join('');
};

describe('build-icons', () => {
  it('crc32 is the PNG checksum', () => {
    expect(crc32(new TextEncoder().encode('123456789'))).toBe(0xcbf43926);
    expect(crc32(new Uint8Array(0))).toBe(0);
  });

  it('writes valid 8-bit RGBA PNG files', () => {
    const rgba = new Uint8Array(3 * 2 * 4).map((_, i) => (i * 37) & 0xff);
    const png = readPng(encodePng(3, 2, rgba));
    expect([png.width, png.height, png.depth, png.colourType]).toEqual([3, 2, 8, 6]);
    expect(Array.from(png.pixels)).toEqual(Array.from(rgba));
  });

  it('colours the mark by the same rule as the art on the page', () => {
    const p = readPiece(json);
    const page = cellColours(logo);
    expect(p.colours).toEqual(page);
    expect(markColumns(p)).toEqual([0, 15]);
  });

  it('lays out the mark with margins, and inside the safe circle when maskable', () => {
    for (const icon of ICONS as { file: string; size: number; maskable: boolean }[]) {
      const g = iconLayout(icon.size, icon.maskable, 15, 8);
      expect(g.u, icon.file).toBeGreaterThan(0);
      expect(g.h, icon.file).toBe(16 * g.u);
      if (icon.maskable) {
        const corner = Math.hypot(g.x - icon.size / 2, g.y - icon.size / 2);
        expect(corner, icon.file).toBeLessThanOrEqual(0.4 * icon.size);
      } else {
        expect(g.x, icon.file).toBeGreaterThanOrEqual(0.1 * icon.size - 1);
        expect(g.y, icon.file).toBeGreaterThanOrEqual(0.1 * icon.size - 1);
      }
    }
    expect(ICONS.map((i: { file: string }) => i.file)).toEqual(['icon-192.png', 'icon-512.png', 'maskable-512.png']);
  });

  it('draws the blocks on the art background, full cells in their exact colour', () => {
    const size = 192;
    const px = renderIcon(json, size, { maskable: false });
    expect(px.length).toBe(size * size * 4);
    for (const [x, y] of [[0, 0], [size - 1, 0], [0, size - 1], [size - 1, size - 1]]) expect(hex(px, size, x!, y!)).toBe('#0b0f14');
    const g = iconLayout(size, false, 15, 8);
    const p = readPiece(json);
    let checked = 0;
    for (let r = 0; r < p.rows; r++) {
      for (let c = 0; c < 15; c++) {
        if (p.cells[r][c] !== 0x2588) continue;
        const x = g.x + c * g.u + Math.floor(g.u / 2);
        const y = g.y + 2 * r * g.u + g.u;
        expect(hex(px, size, x, y), `cell ${r},${c}`).toBe('#' + p.colours[r][c].toString(16).padStart(6, '0'));
        checked++;
      }
    }
    expect(checked).toBeGreaterThan(10);
    for (let i = 3; i < px.length; i += 4) if (px[i] !== 255) throw new Error('icons are opaque');
  });
});
