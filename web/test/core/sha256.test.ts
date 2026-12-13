// The plain-JavaScript SHA-256 (tools/golden/sha256.mjs) against node:crypto (website.md 3.5): every hash the
// reducer computes in the browser must equal the one the golden files were written with.
import crypto from 'node:crypto';
import { describe, expect, it } from 'vitest';
import { sha256Hex } from '../../../tools/golden/sha256.mjs';
import { sha } from '../../../tools/golden/engine.mjs';

const nodeSha = (s: string): string => crypto.createHash('sha256').update(s, 'utf8').digest('hex');

// a small seeded generator, so that a failure can be reproduced
function mulberry32(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const PIECES = [
  'a', 'Z', '0', ' ', '\n', '\t', '"', '\\', '{', '}', ':', ',', '~',
  'ä', 'ö', 'ü', 'Ä', 'Ö', 'Ü', 'ß', '€', '–', '„', '“',
  'ä', 'ö', 'ü', 'Ä', // umlauts in NFD
  'é', 'é', '中', '日', 'Ж',
  '\u{1F68B}', '\u{1F687}', '\u{1F600}', '\u{1F1E6}\u{1F1F9}', // tram, metro, a face, a flag
  '\uD800', '\uDBFF', '\uDC00', '\uDFFF', // lone surrogates
  '\u0000', '\u007f', '\u0080', '߿', 'ࠀ', '￿',
];

function generated(): string[] {
  const out: string[] = ['', 'abc', 'abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'];
  // every length around the block boundaries, ASCII and two-byte
  for (let n = 0; n <= 130; n++) out.push('x'.repeat(n), 'ä'.repeat(n));
  const words = ['Störung', 'Straßenbahn', 'Aufzug außer Betrieb', 'Ersatzverkehr zwischen Schwedenplatz und Praterstern'];
  for (const w of words) out.push(w.normalize('NFC'), w.normalize('NFD'), w.toUpperCase());
  out.push('\u{1F68B}\u{1F687}\u{1F68C}', 'a\uD800b', '\uDC00', 'x\uDBFF', '\uDFFF\uD800');
  const rnd = mulberry32(20261213);
  while (out.length < 1998) {
    const len = Math.floor(rnd() * rnd() * 400);
    let s = '';
    for (let i = 0; i < len; i++) s += PIECES[Math.floor(rnd() * PIECES.length)];
    out.push(s);
  }
  // 1 MB: ASCII, and a mix of every width
  out.push('x'.repeat(1 << 20));
  let mixed = '';
  while (mixed.length < 1 << 20) mixed += 'Störung \u{1F68B} 中日 ä \uD800 ';
  out.push(mixed);
  return out;
}

describe('sha256Hex', () => {
  it('gives the published test vectors', () => {
    expect(sha256Hex('')).toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
    expect(sha256Hex('abc')).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
    expect(sha256Hex('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'))
      .toBe('248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1');
  });

  it('equals node:crypto on 2 000 generated strings', () => {
    const all = generated();
    expect(all.length).toBe(2000);
    const wrong: string[] = [];
    all.forEach((s, i) => {
      if (sha256Hex(s) !== nodeSha(s)) wrong.push(`#${i} (length ${s.length})`);
    });
    expect(wrong).toEqual([]);
  });

  it('is what the reducer hashes with', () => {
    for (const s of ['', 'Störung', 'ä', '\u{1F68B}', '\uD800']) {
      expect(sha(s)).toBe(sha256Hex(s));
      expect(sha(s)).toMatch(/^[0-9a-f]{64}$/);
    }
  });
});
