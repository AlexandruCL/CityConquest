import { hexTail } from './alerts';
import type { PlayAlert } from './types';

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const pad = (n: number) => String(n).padStart(2, '0');
// Local time, as "4 Dec"; fmtDateTime adds " 04:05".
export const fmtDate = (iso: string) => { const d = new Date(iso); return `${d.getDate()} ${MONTHS[d.getMonth()]}`; };
export const fmtDateTime = (iso: string) => { const d = new Date(iso); return `${fmtDate(iso)} ${pad(d.getHours())}:${pad(d.getMinutes())}`; };

export function noticeFor(alert: PlayAlert, now: Date): { text: string; ms: number } | null {
  void now;
  if (alert.kind === 'CAPTURE_REVERTED' && alert.h3) return { text: `Capture reversed: hex …${hexTail(alert.h3)}`, ms: 4000 };
  if (alert.kind === 'SANCTIONED') {
    if (alert.level === 'WARN') return { text: 'You received a warning. Play fair.', ms: 6000 };
    if ((alert.level === 'SUSPEND_24H' || alert.level === 'SUSPEND_7D') && alert.endsAt) {
      return { text: `You are suspended until ${fmtDateTime(alert.endsAt)}.`, ms: 6000 };
    }
  }
  return null;
}
