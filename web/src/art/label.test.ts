// Port of the app's ArtLabelTest: the label slot shows the incident's own line or stays blank, never another line's.
import { describe, expect, it } from 'vitest';
import type { ArtSubject, LineRef } from '../contract';
import { lineKind } from '../ui/lineStyle';
import { vehicleFor } from './index';
import { applyLabel, DRAWN, fits, labelDrawing, labelOf, labelText, subjectOf, type ArtLabel } from './label';
import { allPieces, makePiece, piece as pieceOf, SPACE, type ArtPiece, type LabelSlot } from './pieces';
import { BLOCKS, cellColours, renderCommands, STROKES } from './render';

const piece = (name: string): ArtPiece => {
  const [style, subject] = name.split('-') as ['blocks' | 'lines', ArtSubject];
  return pieceOf({ style, subject });
};
const line = (name: string, type: string | null = null): LineRef => ({ id: null, name, type });
const lines = (...names: string[]): ArtLabel => ({ kind: 'lines', names });
const str = (points: readonly number[]): string => String.fromCodePoint(...points);
const slotCells = (p: ArtPiece, slot: LabelSlot = p.slot!): string => str(p.cells[slot.row]!.slice(slot.col, slot.col + slot.width));
const slotKeys = (p: ArtPiece, slot: LabelSlot = p.slot!): string => str(p.keyCells[slot.row]!.slice(slot.col, slot.col + slot.width));
const inSlot = (slot: LabelSlot, r: number, c: number): boolean => r === slot.row && c >= slot.col && c < slot.col + slot.width;

/** Outside the slot every cell and every drawn cell's key is as before. */
function expectOnlySlotChanged(before: ArtPiece, after: ArtPiece): void {
  const slot = before.slot!;
  expect(after.rows).toBe(before.rows);
  expect(after.cols).toBe(before.cols);
  for (let r = 0; r < before.rows; r++) {
    for (let c = 0; c < before.cols; c++) {
      if (inSlot(slot, r, c)) continue;
      expect(after.cells[r]![c], `cell ${r},${c}`).toBe(before.cells[r]![c]);
      if (before.cells[r]![c] !== SPACE) expect(after.keyCells[r]![c], `key ${r},${c}`).toBe(before.keyCells[r]![c]);
    }
  }
}

const glyphsOf = (p: ArtPiece, label: ArtLabel) => labelDrawing(p, label).commands.filter((c) => c.kind === 'glyph');

describe('substitution', () => {
  it('a fitting line name replaces the drawn one', () => {
    const bim = piece('blocks-bim');
    expect(slotCells(bim)).toBe(' 49 ');
    const on18 = applyLabel(bim, lines('18'));
    expect(slotCells(on18)).toBe(' 18 ');
    expect(slotKeys(on18)).toBe(' nn ');
    expectOnlySlotChanged(bim, on18);
    expect(labelText(bim, lines('18'))).toBe('18');

    const linesBim = piece('lines-bim');
    expect(slotCells(linesBim)).toBe('71');
    const lines18 = applyLabel(linesBim, lines('18'));
    expect(slotCells(lines18)).toBe('18');
    expectOnlySlotChanged(linesBim, lines18);

    expect(slotCells(applyLabel(piece('blocks-ubahn'), lines('U6')))).toBe(' U6 ');
    expect(slotCells(applyLabel(piece('lines-ubahn'), lines('U6')))).toBe('U6');
    // Shorter names are centred with the left margin rounded down; a name as wide as the slot fills it.
    expect(slotCells(applyLabel(piece('blocks-sbahn'), lines('S45')))).toBe('S45 ');
    expect(slotCells(applyLabel(piece('blocks-sbahn'), lines('S7')))).toBe(' S7 ');
    expect(slotCells(applyLabel(bim, lines('5')))).toBe(' 5  ');
    expect(slotCells(applyLabel(linesBim, lines('5')))).toBe('5 ');
    expect(slotCells(applyLabel(bim, lines('1234')))).toBe('1234');
    // The new name is drawn as glyphs in the slot's text colour, exactly where the old one was.
    const glyphs = glyphsOf(bim, lines('18'));
    expect(glyphs.map((g) => (g.kind === 'glyph' ? g.text : ''))).toEqual(['1', '8']);
    const drawnGlyphs = renderCommands(bim).commands.filter((c) => c.kind === 'glyph');
    const pos = (cs: typeof glyphs) => cs.map((g) => (g.kind === 'glyph' ? [g.cx, g.cy, g.rgb] : []));
    expect(pos(glyphs)).toEqual(pos(drawnGlyphs));
  });

  it('a name too wide for the slot leaves it blank', () => {
    const linesBim = piece('lines-bim'); // two cells inside the sign box
    const vrt = applyLabel(linesBim, lines('VRT'));
    expect(labelText(linesBim, lines('VRT'))).toBeNull();
    expect(slotCells(vrt)).toBe('  ');
    expectOnlySlotChanged(linesBim, vrt);

    const bim = piece('blocks-bim'); // four cells
    const long = applyLabel(bim, lines('12345'));
    expect(slotCells(long)).toBe('████');
    expect(slotKeys(long)).toBe('bbbb');
    expectOnlySlotChanged(bim, long);
    // The blank is the body: the side of the tram reads as one unbroken red band and no glyph is left.
    expect(str(long.cells[4]!.slice(30, 53))).toBe('█'.repeat(23));
    expect(glyphsOf(bim, lines('12345'))).toEqual([]);
    // Blocks U-Bahn and S-Bahn fill with their own body key.
    expect(slotKeys(applyLabel(piece('blocks-ubahn'), lines('U12345')))).toBe('ssss');
    expect(slotKeys(applyLabel(piece('blocks-sbahn'), lines('S12345')))).toBe('wwww');
    // Placeholders and empty names never show; no lines at all is blank as well.
    expect(labelText(bim, lines('#777'))).toBeNull();
    expect(labelText(bim, lines('  '))).toBeNull();
    expect(slotCells(applyLabel(bim, lines()))).toBe('████');
    expect(slotCells(applyLabel(piece('lines-ubahn'), lines()))).toBe('  ');
  });

  it('without an incident the drawn label stays', () => {
    expect(labelOf('bim', null)).toEqual(DRAWN);
    expect(labelOf('bim', undefined)).toEqual(DRAWN);
    for (const p of allPieces()) {
      const name = `${p.style}-${p.piece}`;
      expect(applyLabel(p, DRAWN)).toBe(p);
      expect(labelDrawing(p, DRAWN), name).toEqual(renderCommands(p));
      const slot = p.slot;
      if (!slot) continue;
      expect(labelText(p, DRAWN)).toBe(slot.drawn);
      // An incident on the drawn line gives the very same drawing, so one cached drawing serves both.
      expect(labelDrawing(p, lines(slot.drawn)), name).toEqual(renderCommands(p));
    }
    // Pieces without a slot ignore any label.
    const logo = piece('lines-logo');
    expect(logo.slot).toBeNull();
    expect(applyLabel(logo, lines('18'))).toBe(logo);
    expect(labelText(logo, lines('18'))).toBeNull();
  });

  it('an incident with several lines shows the first of the drawn vehicle that fits', () => {
    const mixed = [line('13A'), line('18'), line('5'), line('U6')];
    expect(labelOf('bim', mixed)).toEqual(lines('18', '5'));
    expect(labelOf('ubahn', mixed)).toEqual(lines('U6'));
    const bim = piece('blocks-bim');
    expect(slotCells(applyLabel(bim, labelOf('bim', mixed)))).toBe(' 18 ');
    expect(slotCells(applyLabel(piece('lines-ubahn'), labelOf('ubahn', mixed)))).toBe('U6');
    // Two U-Bahn lines: the first one.
    expect(labelText(piece('lines-ubahn'), labelOf('ubahn', [line('U2'), line('U4')]))).toBe('U2');
    // The first that fits: a three-character tram name is too wide for the Lines tram, which shows the next line.
    const wide = labelOf('bim', [line('100', 'ptTram'), line('18')]);
    expect(wide).toEqual(lines('100', '18'));
    expect(labelText(piece('lines-bim'), wide)).toBe('18');
    expect(labelText(bim, wide)).toBe('100');
    // The source's line type decides, as on the badges.
    expect(labelOf('bim', [line('60', 'ptTram'), line('63', 'ptBusCity')])).toEqual(lines('60'));
    // Lines of another vehicle never show: an S-Bahn drawing for tram lines, or a tram for a bus, stays blank.
    expect(labelOf('sbahn', [line('18'), line('D')])).toEqual(lines());
    expect(slotCells(applyLabel(piece('blocks-sbahn'), labelOf('sbahn', [line('18')])))).toBe('████');
    expect(labelText(bim, labelOf('bim', [line('13A')]))).toBeNull();
    // applyLabel also takes the incident's lines directly (null: no incident, the drawn label).
    expect(slotCells(applyLabel(bim, mixed))).toBe(' 18 ');
    expect(slotCells(applyLabel(bim, [line('13A')]))).toBe('████');
    expect(applyLabel(bim, null)).toBe(bim);
  });

  it('a label leaves every other cell\'s colour as drawn', () => {
    for (const p of allPieces()) {
      const slot = p.slot;
      if (!slot) continue;
      const base = cellColours(p);
      for (const label of [lines('18'), lines(), lines('S45'), lines('5')]) {
        const after = cellColours(applyLabel(p, label), p);
        for (let r = 0; r < p.rows; r++) {
          for (let c = 0; c < p.cols; c++) {
            if (inSlot(slot, r, c)) continue;
            expect(after[r]![c], `${p.style}-${p.piece} ${JSON.stringify(label)} ${r},${c}`).toBe(base[r]![c]);
          }
        }
      }
    }
    // Without the drawn piece's boxes the blank Blocks S-Bahn would recolour its S sign (key u loses the label).
    const sbahn = piece('blocks-sbahn');
    const blank = applyLabel(sbahn, lines());
    expect(cellColours(blank)[7]![25]).not.toBe(cellColours(sbahn)[7]![25]);
    expect(cellColours(blank, sbahn)[7]![25]).toBe(cellColours(sbahn)[7]![25]);
  });
});

describe('the packed slots', () => {
  it('every slot matches its drawing', () => {
    const slots = Object.fromEntries(allPieces().filter((p) => p.slot).map((p) => [`${p.style}-${p.piece}`, p.slot!.drawn]));
    expect(slots).toEqual({
      'blocks-allclear': 'D', 'blocks-bim': '49', 'blocks-sbahn': 'S7', 'blocks-ubahn': 'U1',
      'lines-allclear': '71', 'lines-bim': '71', 'lines-ubahn': 'U1',
    });
    for (const p of allPieces()) {
      const slot = p.slot;
      if (!slot) continue;
      const name = `${p.style}-${p.piece}`;
      expect(slot.row >= 0 && slot.row < p.rows && slot.col >= 0 && slot.col + slot.width <= p.cols, name).toBe(true);
      expect(fits(slot, slot.drawn), name).toBe(true);
      const left = Math.floor((slot.width - slot.drawn.length) / 2);
      expect(slotCells(p), name).toBe(' '.repeat(left) + slot.drawn + ' '.repeat(slot.width - left - slot.drawn.length));
      expect(slotKeys(p).slice(left, left + slot.drawn.length), name).toBe(slot.textKey.repeat(slot.drawn.length));
      expect(slot.textKey in p.keys, name).toBe(true);
      expect(Array.from(slot.blank)).toHaveLength(1);
      if (slot.blank !== ' ') expect(slot.blankKey in p.keys, name).toBe(true);
    }
  });

  it('packed files without a slot still read; a slot outside the grid fails loudly', () => {
    const old = makePiece(JSON.parse('{"style":"lines","piece":"bim","cols":2,"rows":1,"background":"#0b0f14","art":["71"],"mask":["ll"],"keys":{"l":{"from":"#ffffff","to":"#000000","dir":"h"}}}'));
    expect(old.slot).toBeNull();
    expect(applyLabel(old, lines('18'))).toBe(old);
    expect(piece('blocks-bim').slot).toEqual({ row: 4, col: 47, width: 4, drawn: '49', textKey: 'n', blank: '█', blankKey: 'b' });
    const bim = piece('blocks-bim');
    const broken = makePiece({ ...bim, slot: { ...bim.slot!, col: 55 } });
    expect(() => applyLabel(broken, lines('18'))).toThrow(RangeError);
  });

  it('fits: 1 to width letters, digits, inner spaces or hyphens', () => {
    const slot = piece('blocks-bim').slot!;
    expect(fits(slot, '18')).toBe(true);
    expect(fits(slot, ' 18 ')).toBe(true);
    expect(fits(slot, 'D-1')).toBe(true);
    expect(fits(slot, 'Ö 2')).toBe(true);
    expect(fits(slot, '#777')).toBe(false);
    expect(fits(slot, '')).toBe(false);
    expect(fits(slot, '12345')).toBe(false);
    expect(fits(slot, '1/2')).toBe(false);
  });
});

describe('no fixed line names in the art', () => {
  interface Run { row: number; from: number; text: string }
  const isGlyph = (cp: number): boolean => cp !== SPACE && !BLOCKS.has(cp) && !STROKES.has(cp);

  function glyphRuns(p: ArtPiece): Run[] {
    const out: Run[] = [];
    for (let r = 0; r < p.rows; r++) {
      const row = p.cells[r]!;
      let c = 0;
      while (c < p.cols) {
        if (!isGlyph(row[c]!)) {
          c++;
          continue;
        }
        const from = c;
        while (c < p.cols && isGlyph(row[c]!)) c++;
        out.push({ row: r, from, text: str(row.slice(from, c)) });
      }
    }
    return out;
  }

  /** Text drawn into a vehicle that is not a line name: the S-Bahn sign and the Badner Bahn's destination. */
  const FIXED_MARKS: Record<string, string[]> = { sbahn: ['S'], badner: ['BADEN'] };

  /** Drawn text that reads like a line name and is neither the piece's slot nor a known mark. "(O)" is a wheel. */
  function undeclaredLineNames(p: ArtPiece): string[] {
    const wordmark = p.piece === 'logo';
    const slot = p.slot;
    return glyphRuns(p).filter((run) => {
      const looksLikeName = /\p{Nd}/u.test(run.text) || (!wordmark && run.text !== '(O)' && /\p{Lu}/u.test(run.text));
      const isSlot = slot != null && run.row === slot.row && run.from >= slot.col
        && run.from + Array.from(run.text).length <= slot.col + slot.width && run.text === slot.drawn;
      return looksLikeName && !isSlot && !(FIXED_MARKS[p.piece] ?? []).includes(run.text);
    }).map((run) => `${p.style}-${p.piece} row ${run.row} col ${run.from}: "${run.text}"`);
  }

  it('every line name the art draws is a declared slot', () => {
    const pieces = allPieces();
    expect(pieces).toHaveLength(12);
    expect(pieces.flatMap(undeclaredLineNames)).toEqual([]);
    // The check catches a fixed number: the tram without its slot, and a number added anywhere else.
    const bim = piece('blocks-bim');
    expect(undeclaredLineNames(makePiece({ ...bim, slot: null }))).toEqual(['blocks-bim row 4 col 48: "49"']);
    const extra = makePiece({ ...bim, art: bim.art.map((row, r) => (r === 1 ? '13' + row.slice(2) : row)) });
    expect(undeclaredLineNames(extra)).toEqual(['blocks-bim row 1 col 0: "13"']);
    const sb = piece('lines-sbahn');
    const lettered = makePiece({ ...sb, art: sb.art.map((row, r) => (r === 1 ? 'S45' + Array.from(row).slice(3).join('') : row)) });
    expect(undeclaredLineNames(lettered)).toEqual(['lines-sbahn row 1 col 0: "S45"']);
  });
});

describe('which vehicle', () => {
  it('line kinds map to the vehicle of the detail page', () => {
    const samples: [LineRef, ArtSubject | null][] = [
      [line('U2'), 'ubahn'], [line('U6', 'ptMetro'), 'ubahn'], [line('31', 'ptTram'), 'bim'], [line('18'), 'bim'],
      [line('D'), 'bim'], [line('O'), 'bim'], [line('S45'), 'sbahn'], [line('WLB'), 'badner'],
      [line('13A'), null], [line('N25'), null], [line('VRT'), null], [line('#777'), null],
    ];
    for (const [l, want] of samples) {
      expect(subjectOf(lineKind(l)), l.name).toBe(want);
      // The same vehicle the detail page picks for an incident on this one line.
      expect(vehicleFor('WL', 'LINE', [l]), l.name).toBe(want ?? 'logo');
    }
  });
});
