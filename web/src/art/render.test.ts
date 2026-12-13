// Port of the app's ArtRenderTest: the packed assets, cell colours, blocks, glyphs, the stroke table of the 38 code
// points, strokes that meet at cell edges, and whole pieces.
import { describe, expect, it } from 'vitest';
import { ART_INDEX, ART_STYLES, ART_SUBJECTS, allPieces, fileOf, makePiece, piece, SPACE } from './pieces';
import { BLOCKS, cellColours, cellCommands, DOUBLE, GAP, HEAVY, hexOf, LIGHT, mix, renderCommands, STROKES, type ArtCommand } from './render';

const p = (file: string) => {
  const [style, subject] = file.replace(/\.json$/, '').split('-') as [string, string];
  return piece({ style: style as 'blocks', subject: subject as 'logo' });
};

describe('the packed assets', () => {
  it('the index lists twelve pieces that are all bundled', () => {
    expect(ART_INDEX).toHaveLength(12);
    expect(new Set(ART_INDEX.map((e) => e.style))).toEqual(new Set(ART_STYLES));
    expect(new Set(ART_INDEX.map((e) => e.piece))).toEqual(new Set(ART_SUBJECTS));
    for (const e of ART_INDEX) {
      const q = piece({ style: e.style as 'blocks', subject: e.piece as 'logo' });
      expect(fileOf({ style: e.style as 'blocks', subject: e.piece as 'logo' })).toBe(e.file);
      expect(q.cols).toBe(e.cols);
      expect(q.rows).toBe(e.rows);
      expect(q.cells).toHaveLength(q.rows);
      for (const row of q.cells) expect(row).toHaveLength(q.cols);
      for (const row of q.keyCells) expect(row).toHaveLength(q.cols);
    }
    expect(allPieces()).toHaveLength(12);
  });
});

describe('colours', () => {
  /** Expected values of the app's test, from the reference rule of .local/design/ascii/render.mjs. */
  it('cell colours follow the reference gradients', () => {
    const logo = cellColours(p('lines-logo.json'));
    const expectLogo: [number, number, string][] = [
      [1, 1, '#e3000f'], // ╔, key a (h), left end of its box
      [1, 4, '#e81817'],
      [1, 24, '#38c6ff'], // key b (h)
      [1, 52, '#8981ff'],
      [3, 20, '#a9bccf'], // key h, single-column box: t = 0
      [7, 9, '#c9d6e3'], // glyph S, key t
      [7, 45, '#8fa8ff'],
      [6, 1, '#6f8296'], // key r
      [6, 54, '#b8c7d6'],
      [0, 1, '#e3000f'],
      [1, 34, '#3dff9a'], // key o, diagonal: (th + tv) / 2
      [2, 36, '#6affb2'],
      [3, 35, '#6affb2'],
      [4, 35, '#7affba'],
      [5, 38, '#b6ffd9'],
    ];
    for (const [r, c, want] of expectLogo) expect(hexOf(logo[r]![c]!), `lines-logo ${r},${c}`).toBe(want);

    const bim = cellColours(p('blocks-bim.json'));
    const expectBim: [number, number, string][] = [
      [5, 3, '#ffcf6b'], // key i, vertical
      [5, 10, '#9ad4f0'], // key d, vertical
      [4, 48, '#ffe066'],
      [0, 0, '#8494a6'],
      [0, 55, '#d4dce6'],
      [10, 5, '#5b6b7e'],
      [7, 53, '#fff3b0'],
    ];
    for (const [r, c, want] of expectBim) expect(hexOf(bim[r]![c]!), `blocks-bim ${r},${c}`).toBe(want);

    const lines = cellColours(p('lines-bim.json'));
    const expectLines: [number, number, string][] = [[5, 45, '#ffd84d'], [6, 46, '#ffe274'], [7, 45, '#ffec9b'], [8, 53, '#fff6c2']];
    for (const [r, c, want] of expectLines) expect(hexOf(lines[r]![c]!), `lines-bim ${r},${c}`).toBe(want);

    // Empty cells have no colour.
    expect(logo[2]![35]).toBeNull();
  });

  it('mix rounds half up like the reference', () => {
    expect(mix(0x000000, 0x020202, 0.5)).toBe(0x010101);
    expect(mix(0x000000, 0xffffff, 0)).toBe(0x000000);
    expect(mix(0x000000, 0xffffff, 1)).toBe(0xffffff);
    expect(mix(0x000000, 0xffffff, 0.5)).toBe(0x808080); // 127.5 rounds up
  });

  it('a drawn cell whose key has no gradient takes the fallback colour', () => {
    const q = makePiece({ style: 'lines', piece: 'bim', cols: 2, rows: 1, background: '#0b0f14', art: ['█x'], mask: ['zz'], keys: {} });
    expect(cellColours(q)[0]).toEqual([0x9aa7b4, 0x9aa7b4]);
  });
});

describe('blocks and glyphs', () => {
  it('block characters are rectangles of the cell', () => {
    const c = 3;
    const y = 8; // row 4: y = 2 * row
    const box = (cp: number) => {
      const out = cellCommands(cp, c, y, 0x123456);
      expect(out).toHaveLength(1);
      const b = out[0]!;
      if (b.kind !== 'box') throw new Error('not a box');
      return b;
    };
    const check = (cp: number, x: number, top: number, w: number, hh: number, alpha: number): void => {
      const b = box(cp);
      const name = cp.toString(16);
      expect(b.x, `x of ${name}`).toBeCloseTo(c + x, 6);
      expect(b.y, `y of ${name}`).toBeCloseTo(y + top, 6);
      expect(b.w, `w of ${name}`).toBeCloseTo(w, 6);
      expect(b.h, `h of ${name}`).toBeCloseTo(hh, 6);
      expect(b.alpha, `alpha of ${name}`).toBe(alpha);
      expect(b.rgb).toBe(0x123456);
    };
    check(0x2588, 0, 0, 1, 2, 255); // █ full
    check(0x2580, 0, 0, 1, 1, 255); // ▀ upper half
    check(0x2584, 0, 1, 1, 1, 255); // ▄ lower half
    check(0x258c, 0, 0, 0.5, 2, 255); // ▌ left half
    check(0x2590, 0.5, 0, 0.5, 2, 255); // ▐ right half
    check(0x2591, 0, 0, 1, 2, 64); // ░ 25 %
    check(0x2592, 0, 0, 1, 2, 128); // ▒ 50 %
    check(0x2593, 0, 0, 1, 2, 191); // ▓ 75 %
  });

  it('other characters are centred glyphs', () => {
    const out = cellCommands('7'.codePointAt(0)!, 10, 12, 0xffffff);
    expect(out).toEqual([{ kind: 'glyph', cx: 10.5, cy: 13, text: '7', rgb: 0xffffff, alpha: 255 }]);
  });
});

const THE_38 = [
  0x2500, 0x2501, 0x2502, 0x2504, 0x250a, 0x250c, 0x2510, 0x2514, 0x2518, 0x251c, 0x2524, 0x252c, 0x2534,
  0x253c, 0x254e, 0x2550, 0x2551, 0x2554, 0x2557, 0x255a, 0x255d, 0x255e, 0x2560, 0x2561, 0x2564, 0x2566,
  0x2569, 0x256a, 0x256d, 0x256e, 0x256f, 0x2570, 0x2571, 0x2572, 0x2574, 0x2576, 0x2577, 0x257b,
];

describe('box-drawing strokes', () => {
  it('the stroke table is exactly the 38 code points', () => {
    expect(new Set(THE_38).size).toBe(38);
    expect(new Set(STROKES.keys())).toEqual(new Set(THE_38));
    for (const cp of THE_38) expect(STROKES.get(cp)!.length, cp.toString(16)).toBeGreaterThan(0);
  });

  it('every box and block character in the assets is drawn as shapes', () => {
    const used = new Set<number>();
    for (const q of allPieces()) for (const row of q.cells) for (const cp of row) used.add(cp);
    const box = new Set([...used].filter((cp) => cp >= 0x2500 && cp <= 0x257f));
    const blocks = [...used].filter((cp) => cp >= 0x2580 && cp <= 0x259f);
    expect(box).toEqual(new Set(THE_38));
    for (const cp of blocks) expect(BLOCKS.has(cp), cp.toString(16)).toBe(true);
    for (const cp of [...box, ...blocks]) expect(cellCommands(cp, 0, 0, 0).some((c) => c.kind === 'glyph')).toBe(false);
  });

  /** One stroke end on a cell edge: the side, where along the side its centre is, and its width. */
  const r3 = (v: number): number => Math.round(v * 1000) / 1000;
  const port = (side: string, atv: number, width: number): string => `${side}@${r3(atv)}/${r3(width)}`;

  /** The ports of one character drawn at the origin, from its commands alone. */
  function ports(cp: number): Set<string> {
    const out = new Set<string>();
    const near = (a: number, b: number): boolean => Math.abs(a - b) < 1e-4;
    for (const cmd of cellCommands(cp, 0, 0, 0)) {
      switch (cmd.kind) {
        case 'box':
          if (near(cmd.x, 0)) out.add(port('L', cmd.y + cmd.h / 2, cmd.h));
          if (near(cmd.x + cmd.w, 1)) out.add(port('R', cmd.y + cmd.h / 2, cmd.h));
          if (near(cmd.y, 0)) out.add(port('U', cmd.x + cmd.w / 2, cmd.w));
          if (near(cmd.y + cmd.h, 2)) out.add(port('D', cmd.x + cmd.w / 2, cmd.w));
          break;
        case 'arc':
          for (const deg of [cmd.startDeg, cmd.startDeg + cmd.sweepDeg]) {
            const a = (deg * Math.PI) / 180;
            const x = cmd.cx + cmd.radius * Math.cos(a);
            const y = cmd.cy + cmd.radius * Math.sin(a);
            if (near(x, 0)) out.add(port('L', y, cmd.width));
            if (near(x, 1)) out.add(port('R', y, cmd.width));
            if (near(y, 0)) out.add(port('U', x, cmd.width));
            if (near(y, 2)) out.add(port('D', x, cmd.width));
          }
          break;
        case 'line':
          for (const [x, y] of [[cmd.x0, cmd.y0], [cmd.x1, cmd.y1]] as const) out.add(port('C', x * 10 + y, cmd.width));
          break;
        case 'glyph':
          break;
      }
    }
    return out;
  }

  it('strokes meet exactly at cell edges', () => {
    const centre = (side: string): number => (side === 'L' || side === 'R' ? 1 : 0.5);
    const light = (side: string): string[] => [port(side, centre(side), LIGHT)];
    const heavy = (side: string): string[] => [port(side, centre(side), HEAVY)];
    const double = (side: string): string[] => [port(side, centre(side) - GAP, DOUBLE), port(side, centre(side) + GAP, DOUBLE)];
    const corners = (...xy: [number, number][]): string[] => xy.map(([x, y]) => port('C', x * 10 + y, LIGHT));
    const expected = new Map<number, string[]>([
      [0x2500, [...light('L'), ...light('R')]], // ─
      [0x2501, [...heavy('L'), ...heavy('R')]], // ━
      [0x2502, [...light('U'), ...light('D')]], // │
      [0x2504, []], // ┄ dashes stop short of the edges
      [0x250a, []], // ┊
      [0x250c, [...light('R'), ...light('D')]], // ┌
      [0x2510, [...light('L'), ...light('D')]], // ┐
      [0x2514, [...light('R'), ...light('U')]], // └
      [0x2518, [...light('L'), ...light('U')]], // ┘
      [0x251c, [...light('U'), ...light('D'), ...light('R')]], // ├
      [0x2524, [...light('U'), ...light('D'), ...light('L')]], // ┤
      [0x252c, [...light('L'), ...light('R'), ...light('D')]], // ┬
      [0x2534, [...light('L'), ...light('R'), ...light('U')]], // ┴
      [0x253c, [...light('L'), ...light('R'), ...light('U'), ...light('D')]], // ┼
      [0x254e, []], // ╎
      [0x2550, [...double('L'), ...double('R')]], // ═
      [0x2551, [...double('U'), ...double('D')]], // ║
      [0x2554, [...double('R'), ...double('D')]], // ╔
      [0x2557, [...double('L'), ...double('D')]], // ╗
      [0x255a, [...double('R'), ...double('U')]], // ╚
      [0x255d, [...double('L'), ...double('U')]], // ╝
      [0x255e, [...light('U'), ...light('D'), ...double('R')]], // ╞
      [0x2560, [...double('U'), ...double('D'), ...double('R')]], // ╠
      [0x2561, [...light('U'), ...light('D'), ...double('L')]], // ╡
      [0x2564, [...double('L'), ...double('R'), ...light('D')]], // ╤
      [0x2566, [...double('L'), ...double('R'), ...double('D')]], // ╦
      [0x2569, [...double('L'), ...double('R'), ...double('U')]], // ╩
      [0x256a, [...double('L'), ...double('R'), ...light('U'), ...light('D')]], // ╪
      [0x256d, [...light('R'), ...light('D')]], // ╭
      [0x256e, [...light('L'), ...light('D')]], // ╮
      [0x256f, [...light('L'), ...light('U')]], // ╯
      [0x2570, [...light('R'), ...light('U')]], // ╰
      [0x2571, corners([1, 0], [0, 2])], // ╱
      [0x2572, corners([0, 0], [1, 2])], // ╲
      [0x2574, light('L')], // ╴
      [0x2576, light('R')], // ╶
      [0x2577, light('D')], // ╷
      [0x257b, heavy('D')], // ╻
    ]);
    expect(new Set(expected.keys())).toEqual(new Set(THE_38));
    for (const [cp, want] of expected) expect(ports(cp), `ports of ${cp.toString(16)}`).toEqual(new Set(want));
  });

  it('dashed lines stay on the centre line', () => {
    for (const [cp, n] of [[0x2504, 3], [0x250a, 4], [0x254e, 2]] as const) {
      const bars = cellCommands(cp, 0, 0, 0);
      expect(bars).toHaveLength(n);
      for (const b of bars) {
        if (b.kind !== 'box') throw new Error('not a box');
        if (cp === 0x2504) expect(b.y + b.h / 2).toBeCloseTo(1, 5);
        else expect(b.x + b.w / 2).toBeCloseTo(0.5, 5);
      }
    }
  });
});

describe('whole pieces', () => {
  it('render is pure and covers every drawn cell', () => {
    for (const q of allPieces()) {
      const name = `${q.style}-${q.piece}`;
      const a = renderCommands(q);
      expect(renderCommands(q), name).toEqual(a);
      expect(a.background).toBe(0x0b0f14);
      const drawn = q.cells.reduce((n, row) => n + row.filter((cp) => cp !== SPACE).length, 0);
      const glyphs = q.cells.reduce((n, row) => n + row.filter((cp) => cp !== SPACE && !STROKES.has(cp) && !BLOCKS.has(cp)).length, 0);
      expect(a.commands.length, name).toBeGreaterThanOrEqual(drawn);
      expect(a.commands.filter((c) => c.kind === 'glyph').length, name).toBe(glyphs);
      for (const cmd of a.commands) {
        if (cmd.kind !== 'box') continue;
        expect(cmd.x >= -1e-5 && cmd.x + cmd.w <= q.cols + 1e-5, name).toBe(true);
        expect(cmd.y >= -1e-5 && cmd.y + cmd.h <= 2 * q.rows + 1e-5, name).toBe(true);
      }
    }
  });

  it('every drawn cell of every piece has a gradient colour, never the fallback', () => {
    for (const q of allPieces()) {
      const colours = cellColours(q);
      q.cells.forEach((row, r) => row.forEach((cp, c) => {
        if (cp === SPACE) return;
        expect(String.fromCodePoint(q.keyCells[r]![c]!) in q.keys, `${q.style}-${q.piece} ${r},${c}`).toBe(true);
        expect(colours[r]![c]).not.toBeNull();
      }));
    }
  });

  it('commands carry their cell colour; shades carry it with their alpha', () => {
    const q = p('blocks-logo.json');
    const colours = cellColours(q);
    const d = renderCommands(q);
    const byCell = new Map<string, ArtCommand>();
    for (const cmd of d.commands) if (cmd.kind === 'box') byCell.set(`${Math.floor(cmd.y / 2)},${Math.floor(cmd.x)}`, cmd);
    // Row 1, column 4 is a light shade (U+2591) of the radar.
    expect(q.cells[1]![4]).toBe(0x2591);
    const shade = byCell.get('1,4')!;
    expect(shade.alpha).toBe(64);
    expect(shade.rgb).toBe(colours[1]![4]);
  });
});
