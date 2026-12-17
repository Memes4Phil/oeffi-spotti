// The names of the stops that a Wiener Linien message lists only by number, like the app's StopLabels.kt. The packed
// file of the app (tools/build-stop-names.mjs: name;id,id per line) is loaded after the first drawing, as a chunk of
// its own: until then, and when it cannot be loaded, the pages show the number of stops.

/** Where the loaded names are kept in the UI state of the pages. */
export const UI_STOP_LABELS = 'stopLabels';
const SHORT = 3;

export interface StopLabels {
  /** The names, each once, in the order of the file; numbers without a name are counted in a last entry "+2". */
  all(ids: readonly number[]): string[];
  /** For a row: the first names and how many more there are; null when no number has a name. */
  short(ids: readonly number[]): string | null;
}

export function parseStopLabels(text: string): StopLabels {
  const names: string[] = [];
  const indexById = new Map<number, number>();
  for (const line of text.split('\n')) {
    const cut = line.indexOf(';');
    const name = cut < 0 ? '' : line.slice(0, cut).trim();
    if (!name) continue;
    for (const id of line.slice(cut + 1).split(',')) if (/^\s*[0-9]+\s*$/.test(id)) indexById.set(Number(id), names.length);
    names.push(name);
  }
  const list = (ids: readonly number[], limit: number): string[] => {
    const distinct = [...new Set(ids)];
    const known = [...new Set(distinct.flatMap((id) => indexById.get(id) ?? []))].sort((a, b) => a - b);
    if (!known.length) return [];
    const more = Math.max(0, known.length - limit) + distinct.filter((id) => !indexById.has(id)).length;
    return [...known.slice(0, limit).map((k) => names[k]!), ...(more > 0 ? [`+${more}`] : [])];
  };
  return {
    all: (ids) => list(ids, Infinity),
    short: (ids) => list(ids, SHORT).join(' · ') || null,
  };
}

const NONE = parseStopLabels('');

export const stopLabelsOf = (ui: Readonly<Record<string, unknown>>): StopLabels => (ui[UI_STOP_LABELS] as StopLabels | undefined) ?? NONE;

export async function loadStopLabels(): Promise<StopLabels> {
  return parseStopLabels((await import('../../../android/app/src/main/assets/stop-names/names.txt?raw')).default);
}
