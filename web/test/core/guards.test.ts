// Guards over the source tree (website.md 6.1 and 9.0):
// - no markup from strings: no innerHTML and the like anywhere in web/src;
// - every http(s) literal in web/src and tools/snapshot is on the host list of 9.0 (www.wienerlinien.at only in the job);
// - no Vitest file snapshots;
// - no real ÖBB message id (HIM_FREETEXT_ below 9000000) in the web, tools and fixtures files that git tracks;
// - no folder named oebb, build, dist or raw where source lives (git ignores them at any depth, so a file there
//   would silently stay untracked).
// The words being searched for are assembled at run time, so that this file does not match itself.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const rel = (p: string) => path.relative(ROOT, p).split(path.sep).join('/');
const TEXT = /\.(ts|mts|mjs|js|json|css|html|md|yml|yaml|txt|xml|webmanifest|svg)$/i;
// folders git ignores at any depth (root .gitignore; /raw/ only at the root, which is never walked), plus local output
const IGNORED_DIRS = new Set(['node_modules', 'oebb', 'build', 'dist', '.gradle', '.kotlin', '.idea', 'dev-data']);
const IGNORED_FILE = (name: string) => /\.(jsonl|last)$/.test(name) || name.includes('-refused_');

function walk(dir: string, out: string[] = []): string[] {
  if (!fs.existsSync(dir)) return out;
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) {
      if (!IGNORED_DIRS.has(e.name)) walk(p, out);
    } else if (TEXT.test(e.name) && !IGNORED_FILE(e.name)) out.push(p);
  }
  return out;
}
const read = (p: string) => fs.readFileSync(p, 'utf8');
const isTest = (p: string) => /\.test\.ts$/.test(p);

const WEB_SRC = walk(path.join(ROOT, 'web', 'src'));
const SNAPSHOT = walk(path.join(ROOT, 'tools', 'snapshot'));

describe('no markup from strings', () => {
  const words = [['inner', 'HTML'], ['outer', 'HTML'], ['insertAdjacent', 'HTML'], ['document', '.write'], ['createContextual', 'Fragment']]
    .map(([a, b]) => a + b);
  it('web/src uses none of ' + words.length + ' markup sinks', () => {
    const hits: string[] = [];
    for (const f of WEB_SRC) {
      const t = read(f);
      for (const w of words) if (t.includes(w)) hits.push(`${rel(f)}: ${w}`);
    }
    expect(hits).toEqual([]);
  });
});

describe('hosts', () => {
  const ALLOWED = [
    'raw.githubusercontent.com', 'fahrplan.oebb.at', 'helpcenter.wienerlinien.at', 'www.oebb.at', 'www.google.com/maps',
    'www.openstreetmap.org', 'play.google.com', 'github.com/Memes4Phil/oeffi-spotti', 'creativecommons.org', 'data.wien.gv.at',
  ];
  const JOB_ONLY = ['www.wienerlinien.at'];
  // tests may also name local or reserved test hosts; they never ship
  const TEST_ONLY = ['localhost', '127.0.0.1', 'example.com', 'example.org', 'example.test'];
  const URL_LITERAL = new RegExp(['http', 's?://', "[^\\s'\"`)<>\\]]+"].join(''), 'g');
  const fits = (rest: string, prefix: string) => rest === prefix || ['/', '?', '#', ':'].some((c) => rest.startsWith(prefix + c));
  const bad = (files: string[], allowed: (f: string) => string[]) => {
    const out: string[] = [];
    for (const f of files) {
      for (const m of read(f).matchAll(URL_LITERAL)) {
        const rest = m[0].replace(/^https?:\/\//, '');
        if (!allowed(f).some((p) => fits(rest, p))) out.push(`${rel(f)}: ${m[0]}`);
      }
    }
    return out;
  };

  it('web/src names only hosts of the list, and never the Wiener Linien API', () => {
    expect(WEB_SRC.length).toBeGreaterThan(0);
    expect(bad(WEB_SRC, (f) => (isTest(f) ? [...ALLOWED, ...TEST_ONLY] : ALLOWED))).toEqual([]);
  });

  it('tools/snapshot names only hosts of the list', () => {
    expect(SNAPSHOT.map(rel)).toContain('tools/snapshot/run.mjs');
    expect(bad(SNAPSHOT, () => [...ALLOWED, ...JOB_ONLY])).toEqual([]);
  });
});

describe('no file snapshots', () => {
  it('no Vitest snapshot matcher or snapshot folder under web', () => {
    const words = [['toMatch', 'Snapshot'], ['toMatchFile', 'Snapshot'], ['toMatchInline', 'Snapshot'], ['__snap', 'shots__']].map(([a, b]) => a + b);
    const files = [...WEB_SRC, ...walk(path.join(ROOT, 'web', 'test'))];
    const hits: string[] = [];
    for (const f of files) for (const w of words) if (read(f).includes(w)) hits.push(`${rel(f)}: ${w}`);
    expect(hits).toEqual([]);
    const dirs: string[] = [];
    const scan = (d: string) => {
      for (const e of fs.readdirSync(d, { withFileTypes: true })) {
        if (!e.isDirectory() || e.name === 'node_modules' || e.name === 'dist') continue;
        if (e.name === words[3]) dirs.push(rel(path.join(d, e.name)));
        else scan(path.join(d, e.name));
      }
    };
    scan(path.join(ROOT, 'web'));
    expect(dirs).toEqual([]);
  });
});

describe('ÖBB content stays out of tracked files', () => {
  it('no real HimSearch message id in web, tools or fixtures', () => {
    const files = [...walk(path.join(ROOT, 'web')), ...walk(path.join(ROOT, 'tools')), ...walk(path.join(ROOT, 'fixtures'))];
    expect(files.length).toBeGreaterThan(100);
    const id = new RegExp(['HIM_', 'FREETEXT_', '(\\d+)'].join(''), 'g');
    const hits = new Set<string>();
    for (const f of files) {
      for (const m of read(f).matchAll(id)) if (Number(m[1]) < 9_000_000) hits.add(rel(f)); // the file only, never the id
    }
    expect([...hits]).toEqual([]);
  });

  it('no folder named oebb, build, dist or raw in the source trees', () => {
    const banned = new Set(['oebb', 'build', 'dist', 'raw']);
    const found: string[] = [];
    const scan = (d: string) => {
      if (!fs.existsSync(d)) return;
      for (const e of fs.readdirSync(d, { withFileTypes: true })) {
        if (!e.isDirectory() || e.name === 'node_modules') continue;
        const p = path.join(d, e.name);
        if (banned.has(e.name)) found.push(rel(p));
        else scan(p);
      }
    };
    for (const d of ['web/src', 'web/test', 'web/public', 'tools/golden', 'tools/snapshot']) scan(path.join(ROOT, d));
    expect(found).toEqual([]);
  });
});
