import { greatCircleDistance } from 'h3-js';

export const SAFETY_SPEED_KMH = 20;
export const SAFETY_FIXES = 2;

// run counts consecutive fixes that disagree with `shown`.
export type Safety = { shown: boolean; run: number };
export const INITIAL_SAFETY: Safety = { shown: false, run: 0 };

export function nextSafety(state: Safety, speedKmh: number | null | undefined): Safety {
  const fast = typeof speedKmh === 'number' && Number.isFinite(speedKmh) && speedKmh > SAFETY_SPEED_KMH;
  if (fast === state.shown) return { shown: state.shown, run: 0 };
  const run = state.run + 1;
  return run >= SAFETY_FIXES ? { shown: fast, run: 0 } : { shown: state.shown, run };
}

export type TimedFix = { lat: number; lon: number; t: number };

// Phone-reported speed when finite and > 0, else distance over time since the previous fix (t in ms).
export function overlaySpeedKmh(prev: TimedFix | null, cur: TimedFix & { reportedKmh: number | null }): number {
  if (cur.reportedKmh != null && Number.isFinite(cur.reportedKmh) && cur.reportedKmh > 0) return cur.reportedKmh;
  if (!prev) return 0;
  const seconds = (cur.t - prev.t) / 1000;
  if (!(seconds > 0)) return 0;
  const metres = greatCircleDistance([prev.lat, prev.lon], [cur.lat, cur.lon], 'm');
  return Number.isFinite(metres) ? (metres / seconds) * 3.6 : 0;
}
