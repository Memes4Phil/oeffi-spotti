// Text art as shapes on a cell grid, independent of any font: port of the app's ArtRender.kt. The unit of every
// coordinate is one cell width; a cell is 1 wide and 2 tall, so cell (row r, column c) covers x in [c, c + 1] and
// y in [2r, 2r + 2]. Block characters become rectangles, box-drawing characters strokes from the cell centre to
// the edges, every other character one glyph centred in its cell. Colours are 0xRRGGBB with a separate alpha.
import { SPACE, type ArtPiece } from './pieces';

export type ArtCommand =
  /** A filled rectangle; [alpha] (0 to 255) carries the shade of U+2591 to U+2593. */
  | { kind: 'box'; x: number; y: number; w: number; h: number; rgb: number; alpha: number }
  /** A straight stroke with flat ends. */
  | { kind: 'line'; x0: number; y0: number; x1: number; y1: number; width: number; rgb: number; alpha: number }
  /** A circular arc with flat ends; degrees, 0 = towards +x, positive = clockwise (y grows downwards). */
  | { kind: 'arc'; cx: number; cy: number; radius: number; startDeg: number; sweepDeg: number; width: number; rgb: number; alpha: number }
  /** One character centred on (cx, cy), drawn with a bold monospace face at GLYPH_SIZE cell widths. */
  | { kind: 'glyph'; cx: number; cy: number; text: string; rgb: number; alpha: number };

/** Everything needed to draw one piece; [background] is 0xRRGGBB. */
export interface ArtDrawing { cols: number; rows: number; background: number; commands: ArtCommand[] }

/** A stroke of a box-drawing character in cell-local coordinates (x in [0, 1], y in [0, 2]). */
export type Stroke =
  | { kind: 'bar'; x0: number; y0: number; x1: number; y1: number }
  | { kind: 'diagonal'; x0: number; y0: number; x1: number; y1: number; width: number }
  | { kind: 'curve'; cx: number; cy: number; radius: number; startDeg: number; sweepDeg: number; width: number };

/** Stroke widths in cell widths. */
export const LIGHT = 0.16;
export const HEAVY = 0.30;
export const DOUBLE = 0.11;
/** Distance of each line of a double stroke from the centre line. */
export const GAP = 0.21;
/** Glyph size in cell widths: a monospace glyph about 0.6 em wide fills the cell width. */
export const GLYPH_SIZE = 1.6;
/** Colour of a drawn cell whose key has no gradient (never in the packed assets). */
export const FALLBACK_RGB = 0x9aa7b4;

const CX = 0.5;
const CY = 1;

/** U+2588 full, U+2580 upper half, U+2584 lower half, U+258C left half, U+2590 right half; shades U+2591 to U+2593. */
export const BLOCKS: ReadonlyMap<number, { rect: readonly [number, number, number, number]; alpha: number }> = new Map([
  [0x2588, { rect: [0, 0, 1, 2], alpha: 1 }],
  [0x2580, { rect: [0, 0, 1, 1], alpha: 1 }],
  [0x2584, { rect: [0, 1, 1, 1], alpha: 1 }],
  [0x258c, { rect: [0, 0, 0.5, 2], alpha: 1 }],
  [0x2590, { rect: [0.5, 0, 0.5, 2], alpha: 1 }],
  [0x2591, { rect: [0, 0, 1, 2], alpha: 0.25 }],
  [0x2592, { rect: [0, 0, 1, 2], alpha: 0.5 }],
  [0x2593, { rect: [0, 0, 1, 2], alpha: 0.75 }],
] as const);

// ---------- the stroke table ----------

const hBar = (x0: number, x1: number, y: number, w: number): Stroke => ({ kind: 'bar', x0, y0: y - w / 2, x1, y1: y + w / 2 });
const vBar = (x: number, y0: number, y1: number, w: number): Stroke => ({ kind: 'bar', x0: x - w / 2, y0, x1: x + w / 2, y1 });

// Arms from the centre to one edge; they reach half a width past the centre so that corners are filled.
const left = (w = LIGHT): Stroke => hBar(0, CX + w / 2, CY, w);
const right = (w = LIGHT): Stroke => hBar(CX - w / 2, 1, CY, w);
const up = (w = LIGHT): Stroke => vBar(CX, 0, CY + w / 2, w);
const down = (w = LIGHT): Stroke => vBar(CX, CY - w / 2, 2, w);

function dashesH(n: number): Stroke[] {
  const seg = 1 / n;
  const dash = seg * 0.55;
  return Array.from({ length: n }, (_, i) => hBar(i * seg + (seg - dash) / 2, i * seg + (seg + dash) / 2, CY, LIGHT));
}

function dashesV(n: number): Stroke[] {
  const seg = 2 / n;
  const dash = seg * 0.56;
  return Array.from({ length: n }, (_, i) => vBar(CX, i * seg + (seg - dash) / 2, i * seg + (seg + dash) / 2, LIGHT));
}

const curve = (cx: number, cy: number, radius: number, startDeg: number, sweepDeg: number, width: number): Stroke =>
  ({ kind: 'curve', cx, cy, radius, startDeg, sweepDeg, width });
const diagonal = (x0: number, y0: number, x1: number, y1: number, width: number): Stroke => ({ kind: 'diagonal', x0, y0, x1, y1, width });

function buildStrokes(): Map<number, Stroke[]> {
  const d = DOUBLE / 2;
  const top = CY - GAP;
  const bottom = CY + GAP;
  const l = CX - GAP;
  const r = CX + GAP;
  const t = new Map<number, Stroke[]>();
  // Light and heavy lines.
  t.set(0x2500, [left(), right()]); // ─
  t.set(0x2501, [left(HEAVY), right(HEAVY)]); // ━
  t.set(0x2502, [up(), down()]); // │
  t.set(0x2504, dashesH(3)); // ┄
  t.set(0x250a, dashesV(4)); // ┊
  t.set(0x250c, [right(), down()]); // ┌
  t.set(0x2510, [left(), down()]); // ┐
  t.set(0x2514, [right(), up()]); // └
  t.set(0x2518, [left(), up()]); // ┘
  t.set(0x251c, [up(), down(), right()]); // ├
  t.set(0x2524, [up(), down(), left()]); // ┤
  t.set(0x252c, [left(), right(), down()]); // ┬
  t.set(0x2534, [left(), right(), up()]); // ┴
  t.set(0x253c, [left(), right(), up(), down()]); // ┼
  t.set(0x254e, dashesV(2)); // ╎
  // Double lines: two thin strokes GAP either side of the centre line; corners join outer to outer.
  t.set(0x2550, [hBar(0, 1, top, DOUBLE), hBar(0, 1, bottom, DOUBLE)]); // ═
  t.set(0x2551, [vBar(l, 0, 2, DOUBLE), vBar(r, 0, 2, DOUBLE)]); // ║
  t.set(0x2554, [ // ╔
    hBar(l - d, 1, top, DOUBLE), vBar(l, top - d, 2, DOUBLE),
    hBar(r - d, 1, bottom, DOUBLE), vBar(r, bottom - d, 2, DOUBLE),
  ]);
  t.set(0x2557, [ // ╗
    hBar(0, r + d, top, DOUBLE), vBar(r, top - d, 2, DOUBLE),
    hBar(0, l + d, bottom, DOUBLE), vBar(l, bottom - d, 2, DOUBLE),
  ]);
  t.set(0x255a, [ // ╚
    hBar(l - d, 1, bottom, DOUBLE), vBar(l, 0, bottom + d, DOUBLE),
    hBar(r - d, 1, top, DOUBLE), vBar(r, 0, top + d, DOUBLE),
  ]);
  t.set(0x255d, [ // ╝
    hBar(0, r + d, bottom, DOUBLE), vBar(r, 0, bottom + d, DOUBLE),
    hBar(0, l + d, top, DOUBLE), vBar(l, 0, top + d, DOUBLE),
  ]);
  t.set(0x255e, [vBar(CX, 0, 2, LIGHT), hBar(CX, 1, top, DOUBLE), hBar(CX, 1, bottom, DOUBLE)]); // ╞
  t.set(0x2560, [ // ╠
    vBar(l, 0, 2, DOUBLE),
    vBar(r, 0, top + d, DOUBLE), hBar(r - d, 1, top, DOUBLE),
    vBar(r, bottom - d, 2, DOUBLE), hBar(r - d, 1, bottom, DOUBLE),
  ]);
  t.set(0x2561, [vBar(CX, 0, 2, LIGHT), hBar(0, CX, top, DOUBLE), hBar(0, CX, bottom, DOUBLE)]); // ╡
  t.set(0x2564, [hBar(0, 1, top, DOUBLE), hBar(0, 1, bottom, DOUBLE), vBar(CX, bottom - d, 2, LIGHT)]); // ╤
  t.set(0x2566, [ // ╦
    hBar(0, 1, top, DOUBLE),
    hBar(0, l + d, bottom, DOUBLE), vBar(l, bottom - d, 2, DOUBLE),
    hBar(r - d, 1, bottom, DOUBLE), vBar(r, bottom - d, 2, DOUBLE),
  ]);
  t.set(0x2569, [ // ╩
    hBar(0, 1, bottom, DOUBLE),
    hBar(0, l + d, top, DOUBLE), vBar(l, 0, top + d, DOUBLE),
    hBar(r - d, 1, top, DOUBLE), vBar(r, 0, top + d, DOUBLE),
  ]);
  t.set(0x256a, [hBar(0, 1, top, DOUBLE), hBar(0, 1, bottom, DOUBLE), vBar(CX, 0, 2, LIGHT)]); // ╪
  // Rounded corners: a quarter circle of radius one half, then a short straight stem to the edge.
  t.set(0x256d, [curve(1, 1.5, 0.5, 180, 90, LIGHT), vBar(CX, 1.5, 2, LIGHT)]); // ╭
  t.set(0x256e, [curve(0, 1.5, 0.5, 270, 90, LIGHT), vBar(CX, 1.5, 2, LIGHT)]); // ╮
  t.set(0x256f, [curve(0, 0.5, 0.5, 0, 90, LIGHT), vBar(CX, 0, 0.5, LIGHT)]); // ╯
  t.set(0x2570, [curve(1, 0.5, 0.5, 90, 90, LIGHT), vBar(CX, 0, 0.5, LIGHT)]); // ╰
  // Diagonals from corner to corner.
  t.set(0x2571, [diagonal(1, 0, 0, 2, LIGHT)]); // ╱
  t.set(0x2572, [diagonal(0, 0, 1, 2, LIGHT)]); // ╲
  // Half lines.
  t.set(0x2574, [hBar(0, CX, CY, LIGHT)]); // ╴
  t.set(0x2576, [hBar(CX, 1, CY, LIGHT)]); // ╶
  t.set(0x2577, [vBar(CX, CY, 2, LIGHT)]); // ╷
  t.set(0x257b, [vBar(CX, CY, 2, HEAVY)]); // ╻
  return t;
}

/** The 38 box-drawing code points the art uses, with their strokes. */
export const STROKES: ReadonlyMap<number, readonly Stroke[]> = buildStrokes();

/** The commands of one character placed with its top-left corner at (x, y). */
export function cellCommands(cp: number, x: number, y: number, rgb: number, out: ArtCommand[] = []): ArtCommand[] {
  const block = BLOCKS.get(cp);
  const strokes = STROKES.get(cp);
  if (block) {
    const [rx, ry, rw, rh] = block.rect;
    out.push({ kind: 'box', x: x + rx, y: y + ry, w: rw, h: rh, rgb, alpha: Math.min(255, Math.max(0, Math.round(block.alpha * 255))) });
  } else if (strokes) {
    for (const s of strokes) {
      switch (s.kind) {
        case 'bar': out.push({ kind: 'box', x: x + s.x0, y: y + s.y0, w: s.x1 - s.x0, h: s.y1 - s.y0, rgb, alpha: 255 }); break;
        case 'diagonal': out.push({ kind: 'line', x0: x + s.x0, y0: y + s.y0, x1: x + s.x1, y1: y + s.y1, width: s.width, rgb, alpha: 255 }); break;
        case 'curve': out.push({ kind: 'arc', cx: x + s.cx, cy: y + s.cy, radius: s.radius, startDeg: s.startDeg, sweepDeg: s.sweepDeg, width: s.width, rgb, alpha: 255 }); break;
      }
    }
  } else {
    out.push({ kind: 'glyph', cx: x + CX, cy: y + CY, text: String.fromCodePoint(cp), rgb, alpha: 255 });
  }
  return out;
}

/** Linear mix of two RGB colours, each channel rounded half up (as the reference and the app). */
export function mix(from: number, to: number, t: number): number {
  let out = 0;
  for (const shift of [16, 8, 0]) {
    const a = (from >> shift) & 0xff;
    const b = (to >> shift) & 0xff;
    const v = Math.min(255, Math.max(0, Math.round(a + (b - a) * t)));
    out |= v << shift;
  }
  return out;
}

/** "#rrggbb" to 0xRRGGBB. */
export function parseRgb(hex: string): number {
  return parseInt(hex.replace(/^#/, '').slice(0, 6), 16);
}

/** Bounding box [r0, r1, c0, c1] of the drawn cells of each palette key. */
function boxes(p: ArtPiece): Map<number, [number, number, number, number]> {
  const out = new Map<number, [number, number, number, number]>();
  for (let r = 0; r < p.rows; r++) {
    for (let c = 0; c < p.cols; c++) {
      if ((p.cells[r]?.[c] ?? SPACE) === SPACE) continue;
      const k = p.keyCells[r]![c]!;
      const b = out.get(k);
      if (!b) out.set(k, [r, r, c, c]);
      else {
        b[0] = Math.min(b[0], r); b[1] = Math.max(b[1], r); b[2] = Math.min(b[2], c); b[3] = Math.max(b[3], c);
      }
    }
  }
  return out;
}

/**
 * The colour (0xRRGGBB) of every drawn cell, null for an empty one. A key's gradient spans the bounding box of all
 * drawn cells with that key: `t` runs 0..1 across its columns (`h`), its rows (`v`) or the mean of both (`d`), and
 * each channel is the rounded linear mix of `from` and `to`. The boxes come from [gradientsOf] (a key it does not
 * draw: from [piece]); `t` is clamped to 0..1 for a cell outside its key's box.
 */
export function cellColours(piece: ArtPiece, gradientsOf: ArtPiece = piece): (number | null)[][] {
  const bx = boxes(gradientsOf);
  if (gradientsOf !== piece) for (const [k, b] of boxes(piece)) if (!bx.has(k)) bx.set(k, b);
  const clamp = (v: number): number => Math.min(1, Math.max(0, v));
  return Array.from({ length: piece.rows }, (_, r) =>
    Array.from({ length: piece.cols }, (_, c) => {
      if ((piece.cells[r]?.[c] ?? SPACE) === SPACE) return null;
      const k = piece.keyCells[r]![c]!;
      const g = Object.hasOwn(piece.keys, String.fromCodePoint(k)) ? piece.keys[String.fromCodePoint(k)] : undefined;
      if (!g) return FALLBACK_RGB;
      const b = bx.get(k)!;
      const th = b[3] > b[2] ? clamp((c - b[2]) / (b[3] - b[2])) : 0;
      const tv = b[1] > b[0] ? clamp((r - b[0]) / (b[1] - b[0])) : 0;
      const t = g.dir === 'v' ? tv : g.dir === 'd' ? (th + tv) / 2 : th;
      return mix(parseRgb(g.from), parseRgb(g.to), t);
    }),
  );
}

/**
 * Draw commands of [piece]. The gradient boxes come from [gradientsOf] (the piece before its label slot was
 * filled), so that a different label leaves every other cell's colour as it was.
 */
export function renderCommands(piece: ArtPiece, gradientsOf: ArtPiece = piece): ArtDrawing {
  const colours = cellColours(piece, gradientsOf);
  const out: ArtCommand[] = [];
  for (let r = 0; r < piece.rows; r++) {
    const row = piece.cells[r] ?? [];
    for (let c = 0; c < piece.cols; c++) {
      const cp = row[c] ?? SPACE;
      if (cp === SPACE) continue;
      cellCommands(cp, c, 2 * r, colours[r]![c]!, out);
    }
  }
  return { cols: piece.cols, rows: piece.rows, background: parseRgb(piece.background), commands: out };
}

/** "#rrggbb" of 0xRRGGBB. */
export function hexOf(rgb: number): string {
  return '#' + (rgb & 0xffffff).toString(16).padStart(6, '0');
}
