import { hexTail } from './alerts';
import type { PlayAlert } from './types';

// `now` is for the SANCTIONED texts (WK3-9); CAPTURE_REVERTED needs no clock.
export function noticeFor(alert: PlayAlert, now: Date): { text: string; ms: number } | null {
  void now;
  if (alert.kind === 'CAPTURE_REVERTED' && alert.h3) return { text: `Capture reversed: hex …${hexTail(alert.h3)}`, ms: 4000 };
  return null;
}
