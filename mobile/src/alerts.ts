import type { HexProgress, TeamId } from './types';

export type Alert = { h3: string; time: string };
export type AlertState = { alerts: Alert[]; lastContested: Record<string, boolean> };

export const hexTail = (h3: string) => h3.replace(/f+$/, '').slice(-4);

export function alertText(a: Alert): string {
  return `Hex …${hexTail(a.h3)} is under attack  ${a.time}`;
}

export function nextAlerts(
  alerts: Alert[],
  lastContested: Record<string, boolean>,
  frame: HexProgress,
  myTeam: TeamId,
  now: Date,
): AlertState {
  const next = { ...lastContested, [frame.h3]: frame.contested };
  if (frame.owner !== myTeam || !frame.contested || lastContested[frame.h3]) return { alerts, lastContested: next };
  const time = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
  return { alerts: [{ h3: frame.h3, time }, ...alerts].slice(0, 20), lastContested: next };
}
