// The job on the recorded answers (website.md 6.1): the 11 answers the phone recorded on 2026-12-12, given to the
// job 5 minutes apart through main() with --body (no network). After every run the file is valid; at the end its fold
// gives the board and the events of the direct reducer on the same answers, and the local dev window
// (tools/snapshot/dev-window.mjs) holds the very same polls.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { main } from '../../../tools/snapshot/run.mjs';
import { buildDevWindow } from '../../../tools/snapshot/dev-window.mjs';
import { Engine, readWl } from '../../../tools/golden/engine.mjs';
import { boardOut, eventOut, iso, serialize } from '../../../tools/golden/model-json.mjs';
import { foldInputs, parseLog, serializeLog } from '../../../tools/snapshot/log.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const PHONE = path.join(ROOT, 'fixtures', 'raw', '20261212T2123-phone', 'wl');
const FILES = fs.readdirSync(PHONE).filter((f) => f.endsWith('.json')).sort();
const END = Date.parse('2026-12-12T22:20:00.000+01:00');
const AT = (i: number) => END - (FILES.length - 1 - i) * 5 * 60_000;

describe('the job on the 11 recorded phone answers, 5 minutes apart', () => {
  const files = new Map<string, string>();
  const data = path.join('mem', 'data');
  const windowPath = path.join(data, 'wl', 'window.json');
  const messages: string[] = [];

  it('has the 11 answers', () => {
    expect(FILES.length).toBe(11);
  });

  it('records each run into a valid window', async () => {
    for (let i = 0; i < FILES.length; i++) {
      const msgPath = path.join('mem', `msg-${i}.txt`);
      const code = await main(
        ['--data', data, '--body', path.join(PHONE, FILES[i]), '--now', iso(AT(i))!, '--prev-run', '', '--repo-size-kb', '', '--message-file', msgPath],
        {
          fetch: () => { throw new Error('no request may be sent'); },
          now: () => 0,
          print: () => {},
          readFile: async (p: string) => {
            if (files.has(p)) return files.get(p)!;
            if (p.startsWith(PHONE)) return fs.readFileSync(p, 'utf8');
            throw Object.assign(new Error('missing'), { code: 'ENOENT' });
          },
          writeFile: async (p: string, t: string) => { files.set(p, t); },
        },
      );
      expect(code).toBe(0);
      const r = parseLog(files.get(windowPath)!);
      expect(r.ok ? 'valid' : r.why).toBe('valid');
      messages.push(files.get(msgPath)?.trimEnd() ?? '(nothing written)');
    }
    expect(messages).toEqual([
      'wl 21:30 base, 64 items',
      'wl 21:35 +0 ~0 -1, 63 items',
      'wl 21:40 +0 ~1 -1, 62 items',
      'wl 21:45 +1 ~1 -1, 62 items',
      'wl 21:50 +1 ~0 -0, 63 items',
      'wl 21:55 +1 ~2 -0, 64 items',
      'wl 22:00 +0 ~0 -1, 63 items',
      'wl 22:05 +1 ~0 -0, 64 items',
      'wl 22:10 +0 ~0 -1, 63 items',
      'wl 22:15 unchanged (confirms 1 gone)',
      'wl 22:20 +0 ~1 -1, 62 items',
    ]);
  });

  it('folds to the board and the events of the direct reducer', () => {
    const r = parseLog(files.get(windowPath)!);
    if (!r.ok) throw new Error(r.why);
    const folded = new Engine();
    for (const p of foldInputs(r.log)) folded.apply(p);
    const direct = new Engine();
    FILES.forEach((f, i) => {
      const read = readWl(fs.readFileSync(path.join(PHONE, f), 'utf8'));
      direct.apply({ source: 'wl', at: AT(i), ...read } as never);
    });
    expect(serialize(boardOut(folded, END))).toBe(serialize(boardOut(direct, END)));
    expect(serialize(folded.events.map(eventOut))).toBe(serialize(direct.events.map(eventOut)));
    expect(boardOut(folded, END).sections.reduce((n: number, s: any) => n + s.incidentCount, 0)).toBeGreaterThan(10);
  });

  it('the dev window holds the same polls and payloads', () => {
    const r = parseLog(files.get(windowPath)!);
    if (!r.ok) throw new Error(r.why);
    const dev = buildDevWindow(END);
    const body = (l: object) => serializeLog(l as never).split('\n').slice(1).join('\n');
    expect(body(dev) === body(r.log)).toBe(true);
    expect(dev.writtenAt).toBe(iso(END));
    expect(dev.job).toEqual({ ...r.log.job, repoSizeKb: null });
  });
});
