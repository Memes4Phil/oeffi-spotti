// Port of the picker part of the app's ArtRenderTest.
import { describe, expect, it } from 'vitest';
import type { ArtChoice } from '../contract';
import { HEADER_SUBJECTS, pick, pickStyle } from './pick';

/** A small seeded generator, so that the test is the same on every run. */
function seeded(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const same = (a: ArtChoice, b: ArtChoice): boolean => a.subject === b.subject && a.style === b.style;

describe('the art picker', () => {
  it('follows the setting and never repeats on a tap', () => {
    const rng = seeded(7);
    for (let i = 0; i < 50; i++) {
      const blocks = pick(HEADER_SUBJECTS, 'blocks', rng);
      expect(blocks.style).toBe('blocks');
      expect(HEADER_SUBJECTS).toContain(blocks.subject);
      expect(pick(HEADER_SUBJECTS, 'lines', rng).style).toBe('lines');
      const any = pick(HEADER_SUBJECTS, 'random', rng);
      expect(same(any, pick(HEADER_SUBJECTS, 'random', rng, any))).toBe(false);
      const b2 = pick(HEADER_SUBJECTS, 'blocks', rng, blocks);
      expect(same(b2, blocks)).toBe(false);
    }
    expect(HEADER_SUBJECTS).toEqual(['logo', 'bim', 'ubahn', 'sbahn', 'badner']);
    expect(HEADER_SUBJECTS).not.toContain('allclear');
  });

  it('random mixes both styles and reaches every header piece', () => {
    const rng = seeded(11);
    expect(new Set(Array.from({ length: 40 }, () => pickStyle('random', rng)))).toEqual(new Set(['blocks', 'lines']));
    const seen = new Set(Array.from({ length: 200 }, () => {
      const c = pick(HEADER_SUBJECTS, 'random', rng);
      return `${c.style}-${c.subject}`;
    }));
    expect(seen.size).toBe(10);
    expect(pickStyle('lines', rng)).toBe('lines');
    expect(pickStyle('blocks', rng)).toBe('blocks');
  });

  it('with a single option the same piece comes back rather than nothing', () => {
    const only: ArtChoice = { subject: 'logo', style: 'lines' };
    expect(pick(['logo'], 'lines', seeded(1), only)).toEqual(only);
    // A generator that returns 1 (outside [0, 1)) still picks inside the list.
    expect(pick(HEADER_SUBJECTS, 'random', () => 1).subject).toBe('badner');
    expect(() => pick([], 'random', seeded(1))).toThrow(RangeError);
  });
});
