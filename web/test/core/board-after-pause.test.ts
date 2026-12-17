// The board when the page or the snapshot job saw nothing for a while (tools/golden/board.mjs): what the first good
// answer no longer lists is left out, although the reducer ends it only at the second one.
import { describe, expect, it } from 'vitest';
import * as S from '../../../tools/golden/scenario.mjs';
import { Engine } from '../../../tools/golden/engine.mjs';
import * as M from '../../../tools/golden/model-json.mjs';

type Input = Record<string, any>;
const gap = S.listScenarios().find((s: { name: string }) => s.name === 'gap-1657-2123')!;
const inputs: Input[] = S.loadScenario(gap.dir).steps.map((x: { input: Input }) => x.input);
const first = inputs.findIndex((p) => p.at > inputs[0]!.at + 3_600_000);

function linesNow(polls: Input[]): string[] {
  const eng: any = new Engine();
  for (const p of polls) eng.apply(p as never);
  const board: any = M.boardOut(eng, polls[polls.length - 1]!.at);
  return board.sections.find((s: any) => s.id === 'NOW').rows.flatMap((r: any) => r.lines.map((l: any) => l.name)).sort();
}

describe('the board after a pause', () => {
  it('shows after the first answer of 21:23 what the second one confirms', () => {
    expect(linesNow(inputs.slice(0, first))).toEqual(expect.arrayContaining(['1', '12', '31', '60', 'O']));
    expect(linesNow(inputs.slice(0, first + 1))).toEqual(linesNow(inputs.slice(0, first + 2)));
  });

  it('keeps what one answer of normal polling misses, up to 150 seconds', () => {
    const [seen, missing] = [inputs[first - 1]!, inputs[first]!];
    const after = (ms: number) => linesNow([seen, { ...missing, at: seen.at + ms }]);
    expect(after(30_000)).toContain('12');
    expect(after(150_000)).toContain('12');
    expect(after(150_001)).not.toContain('12');
  });
});
