// This browser's ÖBB delivery log (website.md 4.6): the same format as wl/window.json (source oebb), holding the
// denormalized messages that readHim yields, with their texts. It lives under oeffiSpotti.oebb.log.v1 and never
// leaves this browser. Every delivery is recorded (LOCAL_POLICY) and the log keeps 7 days, at most 1 MB.
import type { Delivery, DeliveryLog, RecordResult } from '../contract';
import {
  emptyLog, lastRecorded, LOCAL_POLICY, LOCAL_ROLL, parseLog, recordPoll, rollWindow, serializeLog,
} from '../../../tools/snapshot/log.mjs';
import { CLOCK_SLACK_MS } from './oebbGate';
import { KEYS, utf8Bytes, type Store } from './storage';

const DAY_MS = 86_400_000;
export const BLOCKED_TOKEN = 'blocked_wl_ok';
/** After this many refusals in a row that look like a browser block, ÖBB counts as BLOCKED. */
export const BLOCKED_AFTER = 3;

export type StorageMode = 'local' | 'memory';

export const emptyOebbLog = (): DeliveryLog => emptyLog('oebb', 'oebb.HimSearch');

/** How many of the newest recorded polls in a row were refused as blocked. */
export function blockedStreak(log: DeliveryLog): number {
  let n = 0;
  for (let i = log.polls.length - 1; i >= 0; i--) {
    const p = log.polls[i];
    if (p.outcome === 'REFUSED' && p.why === BLOCKED_TOKEN) n++;
    else break;
  }
  return n;
}

export class LocalLog {
  log: DeliveryLog = emptyOebbLog();
  /** 'memory' when this browser's storage refused the log even after rolling it to one day. */
  mode: StorageMode = 'local';
  /** Why a stored log was dropped: a validateLog token, "shape:source" or "clock". */
  dropped: string | null = null;
  /** UTF-8 size of the serialized log. */
  bytes = 0;
  /** The stored text as last read or written; another tab's write shows as a different text. */
  private text: string | null | undefined = undefined;

  constructor(private readonly store: Store, private readonly now: () => number) {}

  private reset(): void {
    this.log = emptyOebbLog();
    this.bytes = 0;
  }

  /**
   * Adopts the stored log when another tab (or a reload) wrote one that this object has not seen.
   * A stored log that fails validation is removed. Returns true when the log changed.
   */
  sync(): boolean {
    const t = this.store.get(KEYS.oebbLog);
    if (t === this.text) return false;
    if (t == null) {
      if (this.text === undefined) {
        this.text = null;
        return false;
      }
      // removed by another tab ("Daten dieses Browsers löschen"); a memory-only log was never stored, it stays
      if (this.mode === 'memory') return false;
      this.text = null;
      this.reset();
      return true;
    }
    const p = parseLog(t);
    if (!p.ok || p.log.source !== 'oebb') {
      this.dropped = p.ok ? 'shape:source' : p.why;
      this.store.remove(KEYS.oebbLog);
      this.text = null;
      this.reset();
      return true;
    }
    this.text = t;
    this.log = p.log;
    this.mode = 'local';
    this.bytes = utf8Bytes(t);
    return true;
  }

  /** Records one delivery, rolls the window and saves it. Reads the stored log first (another tab may have written). */
  record(d: Delivery): RecordResult {
    this.sync();
    let at = d.at;
    const last = lastRecorded(this.log);
    if (last) {
      const lastAt = Date.parse(last.at);
      if (at <= lastAt) {
        if (lastAt - at > CLOCK_SLACK_MS) {
          // the clock was set back by more than a few minutes: the log's times can no longer be trusted
          this.dropped = 'clock';
          this.reset();
        } else {
          at = lastAt + 1;
        }
      }
    }
    const r = recordPoll(this.log, { ...d, at }, LOCAL_POLICY);
    if (r.recorded) this.save(rollWindow(r.log, Math.max(at, this.now()), LOCAL_ROLL).log);
    return r;
  }

  /** Saves the log; on a full storage it rolls to one day, and if that still fails it keeps the log in memory only. */
  save(next: DeliveryLog): void {
    let log = next;
    let text = serializeLog(log);
    let r = this.store.set(KEYS.oebbLog, text);
    if (r !== 'ok') {
      log = rollWindow(next, this.now(), { ...LOCAL_ROLL, keepMs: DAY_MS }).log;
      text = serializeLog(log);
      r = this.store.set(KEYS.oebbLog, text);
    }
    this.log = log;
    this.bytes = utf8Bytes(text);
    if (r === 'ok') {
      this.mode = 'local';
      this.text = text;
    } else {
      this.mode = 'memory';
    }
  }

  /** Forgets the log (the stored key is removed by the caller with every other key of the site). */
  clear(): void {
    this.reset();
    this.text = null;
    this.mode = 'local';
    this.dropped = null;
  }
}
