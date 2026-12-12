// Self-test of phase0-report.mjs on synthetic evidence. Run: node --test tools/
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';

import { buildReport, parseNight, parseText, stats } from './phase0-report.mjs';

const SCRIPT = fileURLToPath(new URL('./phase0-report.mjs', import.meta.url));
const run = promisify(execFile);

/** A fake device: wall clock `t` and elapsedRealtime `up` advance together until reboot(). */
function device(startWall) {
  const lines = [];
  let wall = startWall;
  let up = 5_000_000;
  return {
    lines,
    at: () => ({ wall, up }),
    advance(ms) {
      wall += ms;
      up += ms;
    },
    reboot(offMs) {
      wall += offMs;
      up = 40_000;
    },
    log(ev, fields = {}) {
      lines.push({ t: wall, up, ev, ...fields });
    },
    /** One call: advances by dur and logs the http line at the end. */
    http(key, out, dur, extra = {}) {
      const st = up;
      this.advance(dur);
      this.log('http', { key, out, why: out === 'ok' ? '' : 'x', wait: 0, dur, st_up: st, end_up: up, code: out === 'ok' ? 200 : 0, bytes: 100, items: 3, new: 0, fails: 0, next: wall + 15_000, ...extra });
    },
    tick(seq, extra = {}) {
      this.log('tick', { seq, late: 200, missed: 0, hold: ['watch'], scr: false, idle: false, lidle: false, psave: false, net: 'wifi', batt: 80, uah: 4_000_000, chg: false, ...extra });
    },
  };
}

// 2026-12-01 22:30 Vienna (UTC+1).
const T0 = Date.UTC(2026, 11, 1, 21, 30, 0);

/** Evening session with one too-close WL pair and one too-close HimSearch pair, then a night, then a clean morning session after a reboot. */
function scenario({ violate = true } = {}) {
  const d = device(T0);
  d.log('proc_start', { ver: '0.1', sdk: 37, boot: 3, sr: 0, notif: true, exempt: true, exact: true, bucket: 5, was_watch: 0, suppressed: false, exits: [{ ts: T0 - 60_000, reason: 10, rname: 'USER_REQUESTED', status: 0, imp: 400, desc: 'stop' }] });
  d.log('proc_trig', { trig: 'alarm' });
  d.log('alarm_fired', { at: T0 - 1_500, late: 1_500, want: true });
  d.log('svc', { act: 'started', why: 'alarm', again: false });
  // 10 ticks, 30 s apart; lateness 200 ms, except: tick 3 light idle 2 s, tick 4 deep idle 8 s, tick 5 deep 45 s with one missed slot.
  for (let s = 0; s < 10; s++) {
    const extra = { batt: 80 - (s === 9 ? 1 : 0), uah: 4_000_000 - s * 5_000 };
    if (s === 3) Object.assign(extra, { lidle: true, late: 2_000 });
    if (s === 4) Object.assign(extra, { idle: true, late: 8_000 });
    if (s === 5) Object.assign(extra, { idle: true, late: 45_000, missed: 1 });
    d.tick(s, extra);
    d.http('wl', 'ok', 500);
    if (s % 2 === 0) d.http('oebb:HimSearch', s === 2 ? 'refused' : 'ok', 700, s === 2 ? { why: 'http_503', code: 503 } : {});
    d.advance(s === 5 && violate ? 11_000 : 29_500); // even slot 30.7 s, odd 30.0 s: HimSearch pairs 60.7 s apart
    if (s === 5 && violate) {
      d.http('wl', 'cancel', 300); // a cancelled call still counts
      d.advance(17_000); // slot 5 shrinks to 28.8 s, so one HimSearch pair is 59.5 s apart
    }
  }
  d.log('change', { src: 'wl', ids: ['a1'], n: 1, gone: 0, seed: false, notified_at: d.at().wall + 400 });
  d.log('mystery_event', { foo: 1 }); // unknown event
  d.log('tick'); // tick without any fields
  d.log('svc', { act: 'stopped', why: 'window_end' });
  // Night: worker every 15 min, then one 2.5 h gap.
  let lastWork = null;
  for (let i = 0; i < 6; i++) {
    d.advance(i === 5 ? 9_000_000 : 900_000);
    d.log('work', { gap: lastWork === null ? -1 : d.at().up - lastWork, act: 'poll', bucket: 5 });
    lastWork = d.at().up;
  }
  // Reboot in the night; the clean morning session follows.
  d.reboot(3_600_000);
  d.log('proc_start', { ver: '0.1', sdk: 37, boot: 4, sr: 2, notif: true, exempt: true, exact: true, bucket: 10, exits: [] });
  d.log('proc_trig', { trig: 'boot' });
  d.advance(3 * 3_600_000);
  d.log('svc', { act: 'started', why: 'alarm', again: false });
  for (let s = 0; s < 4; s++) {
    d.tick(s, { batt: 76 - (s === 3 ? 1 : 0), uah: 3_850_000 - s * 10_000 });
    d.http('wl', 'ok', 400);
    d.http('wl', 'skip', 0, { st_up: 0, end_up: 0 });
    d.advance(29_600);
  }
  return d.lines;
}

function toText(lines) {
  return lines.map((l) => JSON.stringify(l)).join('\n') + '\n';
}

function report(lines, extraText = '') {
  const parsed = parseText(toText(lines) + extraText, 'evidence-20261201.jsonl');
  return buildReport(parsed.records, { files: ['evidence-20261201.jsonl'], bad: parsed.bad });
}

test('parser skips bad lines, BOM and blanks', () => {
  const p = parseText('﻿{"ev":"tick","t":1}\r\n\r\nnot json\n[1,2]\n{"ev":"svc"}\n{"t":', 'f');
  assert.equal(p.records.length, 2);
  assert.equal(p.bad, 3);
});

test('stats median', () => {
  assert.deepEqual(stats([3, 1, 2, 10]), { n: 4, min: 1, median: 2.5, max: 10 });
  assert.equal(stats([]).n, 0);
});

test('night spec', () => {
  assert.deepEqual(parseNight('22-7'), { from: 22, to: 7 });
  assert.equal(parseNight('x'), null);
});

test('sessions, ticks, lateness and Doze', () => {
  const rep = report(scenario());
  assert.equal(rep.sessions.length, 2);
  const [ev, mo] = rep.sessions;
  assert.equal(ev.endReason, 'stopped:window_end');
  assert.equal(ev.origin, 'alarm');
  assert.equal(ev.ticks.count, 11); // 10 plus the empty tick
  assert.deepEqual(ev.ticks.lateHist, { under_1s: 7, '1_to_5s': 1, '5_to_30s': 1, over_30s: 1 });
  assert.equal(ev.ticks.lateUnknown, 1);
  assert.equal(ev.ticks.missed, 1);
  assert.equal(ev.doze.deep.ticks, 2);
  assert.equal(ev.doze.light.ticks, 1);
  assert.equal(ev.doze.deep.late.max, 45_000);
  assert.equal(mo.endReason, 'open_at_end_of_data');
  assert.equal(mo.ticks.count, 4);
  assert.equal(mo.ticks.longestGap.ms, 30_000);
});

test('spacing FAIL for WL end-to-start and OEBB start-to-start', () => {
  const rep = report(scenario());
  const wl = rep.overall.spacing.wl;
  assert.equal(wl.mode, 'end_to_start');
  assert.equal(wl.min.ms, 11_000);
  assert.equal(wl.under, 1);
  const oebb = rep.overall.spacing.oebb;
  assert.equal(oebb.mode, 'start_to_start');
  assert.ok(oebb.min.ms < 60_000, `oebb min ${oebb.min.ms}`);
  assert.equal(rep.fails.length, 2);
  assert.match(rep.fails[0], /^FAIL wl end to start spacing 11\.0 s < 15\.0 s/);
  assert.match(rep.fails[1], /^FAIL oebb:HimSearch start to start/);
});

test('clean data has no FAIL and skips do not count', () => {
  const rep = report(scenario({ violate: false }));
  assert.equal(rep.fails.length, 0);
  assert.ok(rep.overall.spacing.wl.min.ms >= 15_000);
  assert.ok(rep.overall.spacing.oebb.min.ms >= 60_000);
  assert.equal(rep.overall.http.wl.out.skip, 4);
});

test('cross-boot spacing uses the wall clock', () => {
  const rep = report(scenario({ violate: false }));
  // The last evening call and the first morning call are hours apart, not negative.
  assert.ok(rep.overall.spacing.wl.min.ms > 0);
});

test('http outcomes, change latency, alarms, processes', () => {
  const rep = report(scenario());
  assert.equal(rep.overall.http['oebb:HimSearch'].out.refused, 1);
  assert.equal(rep.overall.http['oebb:HimSearch'].why['refused:http_503'], 1);
  assert.equal(rep.overall.changes.notified, 1);
  assert.ok(rep.overall.changes.latencyMs.min >= 400);
  assert.equal(rep.overall.alarms.late.max, 1_500);
  assert.equal(rep.overall.processes.starts, 2);
  assert.deepEqual(rep.overall.processes.trigs, { alarm: 1, boot: 1 });
  assert.equal(rep.overall.processes.exitReasons.USER_REQUESTED, 1);
  assert.equal(rep.overall.processes.list[1].srName, 'boot_complete');
});

test('worker gaps overnight and battery', () => {
  const rep = report(scenario());
  const w = rep.overall.workers;
  assert.equal(w.runs, 6);
  assert.equal(w.gaps.n, 5);
  assert.equal(w.gaps.max, 9_000_000);
  assert.equal(w.gaps.over20min, 1);
  assert.equal(w.gaps.over2h, 1);
  assert.equal(w.overnightGaps.n, 5);
  const b = rep.sessions[0].battery;
  assert.equal(b.dropPct, 1);
  assert.equal(b.dropUah, 45_000);
  assert.ok(b.dropPctPerHour > 0);
  assert.equal(b.charging, false);
  assert.equal(rep.overall.idleStretches.length, 1);
  assert.equal(rep.overall.idleStretches[0].overnight, true);
  assert.equal(rep.overall.idleStretches[0].battery.dropPct, 3);
});

test('unknown events and missing fields are tolerated', () => {
  const rep = report(scenario(), '{"ev":"http"}\n{"ev":"proc_start","exits":"nope"}\n{"ev":"change","seed":true}\ngarbage\n');
  assert.equal(rep.input.unknownEvents.mystery_event, 1);
  assert.equal(rep.input.badLines, 1);
  assert.ok(rep.warnings.some((w) => w.includes('mystery_event')));
});

test('CLI prints text and JSON and exits 1 on FAIL', async () => {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'phase0-report-'));
  try {
    await writeFile(path.join(dir, 'evidence-20261201.jsonl'), toText(scenario()));
    const text = await run(process.execPath, [SCRIPT, dir]).then(
      () => assert.fail('expected exit code 1'),
      (e) => {
        assert.equal(e.code, 1);
        return e.stdout;
      },
    );
    assert.match(text, /!!!!! FAIL wl/);
    assert.match(text, /== Watch sessions \(2\) ==/);
    const js = await run(process.execPath, [SCRIPT, dir, '--json']).catch((e) => e);
    const parsed = JSON.parse(js.stdout);
    assert.equal(parsed.sessions.length, 2);

    await writeFile(path.join(dir, 'evidence-20261201.jsonl'), toText(scenario({ violate: false })));
    const ok = await run(process.execPath, [SCRIPT, dir]);
    assert.match(ok.stdout, /no spacing FAIL/);

    const missing = await run(process.execPath, [SCRIPT, path.join(dir, 'nope')]).catch((e) => e);
    assert.equal(missing.code, 2);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});
