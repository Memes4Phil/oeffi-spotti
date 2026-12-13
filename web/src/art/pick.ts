// Random choices of art, port of the app's ArtPicker.kt. Pure: the random source comes in.
import type { ArtChoice, ArtStyle, ArtStyleSetting, ArtSubject } from '../contract';
import { ART_STYLES } from './pieces';

/** What the header of the start page may show: the logo or one of the four vehicles. */
export const HEADER_SUBJECTS: readonly ArtSubject[] = ['logo', 'bim', 'ubahn', 'sbahn', 'badner'];

const nextInt = (rng: () => number, n: number): number => Math.min(n - 1, Math.floor(rng() * n));

/** The style for a setting; "random" mixes both. */
export function pickStyle(setting: ArtStyleSetting, rng: () => number): ArtStyle {
  if (setting === 'blocks' || setting === 'lines') return setting;
  return ART_STYLES[nextInt(rng, ART_STYLES.length)]!;
}

/**
 * A random subject of [subjects] in a style from [setting]. When [avoid] is given and another choice is possible,
 * the result differs from it, so that a tap always shows something new.
 */
export function pick(subjects: readonly ArtSubject[], setting: ArtStyleSetting, rng: () => number, avoid?: ArtChoice | null): ArtChoice {
  const styles: readonly ArtStyle[] = setting === 'random' ? ART_STYLES : [setting];
  const options = subjects.flatMap((subject) => styles.map((style) => ({ subject, style })));
  const others = options.filter((o) => !(avoid && o.subject === avoid.subject && o.style === avoid.style));
  const pool = others.length ? others : options;
  if (pool.length === 0) throw new RangeError('no art subjects to pick from');
  return pool[nextInt(rng, pool.length)]!;
}
