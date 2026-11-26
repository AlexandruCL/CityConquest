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
