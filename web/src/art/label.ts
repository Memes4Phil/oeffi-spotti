// Puts the right line name into a piece's label slot: port of the app's ArtLabel.kt (ArtLabels.of, fits, text,
// apply, drawing). Pure.
import type { ArtSubject, LineRef } from '../contract';
import { lineKind, type LineKind } from '../ui/lineStyle';
import { SPACE, makePiece, type ArtPiece, type LabelSlot } from './pieces';
import { renderCommands, type ArtDrawing } from './render';

/**
 * What the label slot shows. `drawn`: the line name drawn in the art, for decorative places with no incident.
 * `lines`: the names of an incident's own lines that ride the drawn vehicle, in the incident's order; the slot shows
 * the first one that fits it, and stays blank when none fits. Never another line's name.
 */
export type ArtLabel = { kind: 'drawn' } | { kind: 'lines'; names: readonly string[] };

export const DRAWN: ArtLabel = { kind: 'drawn' };

/** The vehicle drawing a line rides in; null for buses, night buses and other lines (they have no vehicle art). */
export function subjectOf(kind: LineKind): ArtSubject | null {
  switch (kind) {
    case 'METRO': return 'ubahn';
    case 'TRAM': return 'bim';
    case 'SBAHN': return 'sbahn';
    case 'BADNER': return 'badner';
    default: return null;
  }
}

/** `drawn` where there is no incident ([incidentLines] null), otherwise the incident's lines whose vehicle is [subject]. */
export function labelOf(subject: ArtSubject, incidentLines: readonly LineRef[] | null | undefined): ArtLabel {
  if (incidentLines == null) return DRAWN;
  return { kind: 'lines', names: incidentLines.filter((l) => subjectOf(lineKind(l)) === subject).map((l) => l.name.trim()) };
}

const LETTER_OR_DIGIT = /^[\p{L}\p{Nd}]$/u;

/** True when [name] fits [slot]: 1 to `width` letters, digits, inner spaces or hyphens (so "#777" never does). */
export function fits(slot: LabelSlot, name: string): boolean {
  const points = Array.from(name.trim());
  return points.length > 0 && points.length <= slot.width && points.every((ch) => ch === ' ' || ch === '-' || LETTER_OR_DIGIT.test(ch));
}

/** The text the slot of [piece] shows for [label]; null when the slot is blank or the piece has no slot. */
export function labelText(piece: ArtPiece, label: ArtLabel): string | null {
  const slot = piece.slot;
  if (!slot) return null;
  if (label.kind === 'drawn') return slot.drawn;
  return label.names.map((n) => n.trim()).find((n) => fits(slot, n)) ?? null;
}

const fromPoints = (points: readonly number[]): string => String.fromCodePoint(...points);

/**
 * [piece] with its slot filled for [label]: the text centred (left margin rounded down) on empty cells in the slot's
 * text key, or every cell the slot's blank when there is no text. A piece without a slot, or `drawn`, comes back
 * unchanged. A slot that does not fit the grid throws: showing the drawn name instead could show another line's.
 */
export function applyLabel(piece: ArtPiece, labelOrLines: ArtLabel | readonly LineRef[] | null): ArtPiece {
  // An incident's lines (or null for no incident) give the label of the piece's own vehicle, as ArtLabels.of.
  const label: ArtLabel = labelOrLines == null || Array.isArray(labelOrLines)
    ? labelOf(piece.piece as ArtSubject, labelOrLines as readonly LineRef[] | null)
    : (labelOrLines as ArtLabel);
  const slot = piece.slot;
  if (!slot || label.kind === 'drawn') return piece;
  if (!(slot.row >= 0 && slot.row < piece.rows && slot.col >= 0 && slot.width >= 1 && slot.col + slot.width <= piece.cols)) {
    throw new RangeError(`slot outside ${piece.style}-${piece.piece}`);
  }
  const art = [...piece.cells[slot.row]!];
  const keys = [...piece.keyCells[slot.row]!];
  const text = labelText(piece, label);
  if (text == null) {
    const blank = slot.blank.codePointAt(0)!;
    const blankKey = blank === SPACE ? SPACE : slot.blankKey.codePointAt(0)!;
    for (let c = slot.col; c < slot.col + slot.width; c++) {
      art[c] = blank;
      keys[c] = blankKey;
    }
  } else {
    const points = Array.from(text, (ch) => ch.codePointAt(0)!);
    const left = Math.floor((slot.width - points.length) / 2);
    const textKey = slot.textKey.codePointAt(0)!;
    for (let i = 0; i < slot.width; i++) {
      const cp = points[i - left];
      art[slot.col + i] = cp ?? SPACE;
      keys[slot.col + i] = cp == null || cp === SPACE ? SPACE : textKey;
    }
  }
  return makePiece({
    ...piece,
    art: piece.art.map((row, r) => (r === slot.row ? fromPoints(art) : row)),
    mask: Array.from({ length: piece.rows }, (_, r) => (r === slot.row ? fromPoints(keys) : piece.mask[r] ?? '')),
  });
}

/** The draw commands of [piece] with its slot filled for [label]; colours outside the slot stay as drawn. */
export function labelDrawing(piece: ArtPiece, label: ArtLabel): ArtDrawing {
  return renderCommands(applyLabel(piece, label), piece);
}
