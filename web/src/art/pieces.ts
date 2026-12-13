// The packed text-art pieces of the app (android/app/src/main/assets/art), bundled as they are: no copy, and
// `node tools/build-art.mjs --check` stays the only packing check. Port of the app's ArtPiece.kt.
import type { ArtChoice, ArtStyle, ArtSubject } from '../contract';

/** A two-colour gradient of one palette key: `h` across columns, `v` across rows, `d` the mean of both. */
export interface Gradient { from: string; to: string; dir: string }

/**
 * The label slot of a piece: the [width] cells of row [row] from column [col] where the drawing shows a line name,
 * [drawn], centred; a label takes the palette key [textKey]; a blank slot is filled with [blank] in key [blankKey].
 */
export interface LabelSlot { row: number; col: number; width: number; drawn: string; textKey: string; blank: string; blankKey: string }

/** One packed piece; [cells] and [keyCells] are the drawing and its palette keys as code points, padded to [cols]. */
export interface ArtPiece {
  readonly style: string;
  readonly piece: string;
  readonly cols: number;
  readonly rows: number;
  readonly background: string;
  readonly art: readonly string[];
  readonly mask: readonly string[];
  readonly keys: Readonly<Record<string, Gradient>>;
  readonly slot: LabelSlot | null;
  readonly cells: readonly (readonly number[])[];
  readonly keyCells: readonly (readonly number[])[];
}

export const SPACE = 0x20;

const codePoints = (s: string): number[] => Array.from(s, (ch) => ch.codePointAt(0)!);

/** A piece from its packed JSON (or a changed copy): the cell grids are derived from [art] and [mask]. */
export function makePiece(p: {
  style: string; piece: string; cols: number; rows: number; background: string;
  art: readonly string[]; mask: readonly string[]; keys: Readonly<Record<string, Gradient>>; slot?: LabelSlot | null;
}): ArtPiece {
  const pad = (points: readonly number[]): number[] => Array.from({ length: p.cols }, (_, c) => points[c] ?? SPACE);
  return {
    style: p.style,
    piece: p.piece,
    cols: p.cols,
    rows: p.rows,
    background: p.background,
    art: [...p.art],
    mask: [...p.mask],
    keys: p.keys,
    slot: p.slot ?? null,
    cells: p.art.map((row) => pad(codePoints(row))),
    keyCells: Array.from({ length: p.rows }, (_, r) => pad(codePoints(p.mask[r] ?? ''))),
  };
}

const FILES = import.meta.glob('../../../android/app/src/main/assets/art/*.json', { eager: true, import: 'default' }) as Record<string, unknown>;

/** The index of the packed folder: style, piece, file, grid size. */
export interface ArtIndexEntry { style: string; piece: string; file: string; cols: number; rows: number }

const fileName = (path: string): string => path.slice(path.lastIndexOf('/') + 1);

export const ART_INDEX: readonly ArtIndexEntry[] =
  (Object.entries(FILES).find(([path]) => fileName(path) === 'index.json')?.[1] as ArtIndexEntry[] | undefined) ?? [];

const PIECES = new Map<string, ArtPiece>();
for (const [path, json] of Object.entries(FILES)) {
  const name = fileName(path);
  if (name === 'index.json') continue;
  PIECES.set(name, makePiece(json as Parameters<typeof makePiece>[0]));
}

/** File name of a choice, as tools/build-art.mjs writes it. */
export function fileOf(choice: ArtChoice): string {
  return `${choice.style}-${choice.subject}.json`;
}

/** The packed piece of a choice; throws when the asset is missing (the build check keeps all twelve). */
export function piece(choice: ArtChoice): ArtPiece {
  const p = PIECES.get(fileOf(choice));
  if (!p) throw new Error(`no art piece ${fileOf(choice)}`);
  return p;
}

/** Every packed piece, sorted by file name. */
export function allPieces(): ArtPiece[] {
  return [...PIECES.entries()].sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0)).map(([, p]) => p);
}

export const ART_STYLES: readonly ArtStyle[] = ['blocks', 'lines'];
export const ART_SUBJECTS: readonly ArtSubject[] = ['logo', 'bim', 'ubahn', 'sbahn', 'badner', 'allclear'];
