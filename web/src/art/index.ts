// The art of the site: the app's packed pieces drawn by the same rules (website.md 5.10).
import '../styles/art.css';
import { h, type ArtChoice, type ArtSubject, type Kind, type Lang, type LineRef, type Operator, type VNode } from '../contract';
import { appString } from '../i18n/strings';
import { lineKind } from '../ui/lineStyle';
import { labelDrawing, labelOf, labelText } from './label';
import { mountArt } from './paint';
import { fileOf, piece } from './pieces';
import type { ArtDrawing } from './render';

export { HEADER_SUBJECTS, pick, pickStyle } from './pick';
export { piece, allPieces, makePiece, ART_INDEX, type ArtPiece, type LabelSlot } from './pieces';
export { renderCommands, cellColours, cellCommands, BLOCKS, STROKES, type ArtCommand, type ArtDrawing } from './render';
export { applyLabel, labelOf, labelText, labelDrawing, fits, subjectOf, type ArtLabel } from './label';

/**
 * The drawing that fits an incident, port of LineStyle.vehicle: tram → bim, U-Bahn → ubahn, S-Bahn and other ÖBB
 * rail → sbahn, Badner Bahn → badner, otherwise the logo. The first line that names a vehicle decides.
 */
export function vehicleFor(op: Operator, kind: Kind, lines: readonly LineRef[]): ArtSubject {
  for (const line of lines) {
    switch (lineKind(line)) {
      case 'METRO': return 'ubahn';
      case 'TRAM': return 'bim';
      case 'SBAHN': return 'sbahn';
      case 'BADNER': return 'badner';
      default: break;
    }
  }
  if (op === 'OEBB' && kind !== 'LIFT' && kind !== 'ESCALATOR') return 'sbahn';
  return 'logo';
}

/** "Zeichnung: Straßenbahn" and so on: the app's art_* strings. */
export function artDescription(subject: ArtSubject, lang: Lang): string {
  return appString(lang, `art_${subject}`);
}

/** Drawings by piece and the text its slot shows (as the app's ArtStore): one drawing serves the drawn label and its own line. */
const drawings = new Map<string, ArtDrawing>();

function drawingKey(choice: ArtChoice, lines: readonly LineRef[] | null | undefined): { key: string; draw: () => ArtDrawing } {
  const p = piece(choice);
  const label = labelOf(choice.subject, lines);
  const text = labelText(p, label);
  return { key: `${fileOf(choice)}|${text ?? ''}`, draw: () => labelDrawing(p, label) };
}

/** The draw commands of a choice with the label for [lines] (null: the drawn label). Cached. */
export function drawingFor(choice: ArtChoice, lines?: readonly LineRef[] | null): ArtDrawing {
  const { key, draw } = drawingKey(choice, lines);
  let d = drawings.get(key);
  if (!d) {
    d = draw();
    drawings.set(key, d);
  }
  return d;
}

/**
 * One piece on its own dark card. The card is keyed by [o.key] and stays, so focus on a tappable card survives a
 * new choice; the inner stage is keyed by the piece and its label and is opaque to the renderer: its canvases
 * belong to the painter. [o.lines]: null on decorative places (the drawn line name stays); on an incident its
 * lines, so that the label slot shows the incident's own line or stays blank.
 */
export function artNode(choice: ArtChoice, o: { lang: Lang; key: string; lines?: readonly LineRef[] | null; onTap?: () => void }): VNode {
  const p = piece(choice);
  const { key } = drawingKey(choice, o.lines);
  const description = artDescription(choice.subject, o.lang);
  const stage = h('div', {
    key: `stage:${key}`,
    class: 'art__stage',
    'data-opaque': true,
    'data-art': key,
    style: { 'aspect-ratio': `${p.cols} / ${2 * p.rows}` },
    onmount: (el: Element) => mountArt(el, drawingFor(choice, o.lines)),
  });
  if (o.onTap) {
    return h('button', {
      key: o.key,
      type: 'button',
      class: 'art art--tap',
      'aria-label': `${description}, ${appString(o.lang, 'art_tap_hint')}`,
      onclick: o.onTap,
    }, stage);
  }
  return h('div', { key: o.key, class: 'art', role: 'img', 'aria-label': description }, stage);
}
