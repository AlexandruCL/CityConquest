import { config } from './config';
import type { HexState } from './types';

export async function fetchHexes(bbox: [number, number, number, number]): Promise<HexState[]> {
  const res = await fetch(`${config.queryUrl}/v1/hexes?bbox=${bbox.join(',')}&res=9`, {
    headers: { Authorization: `Bearer dev-${config.playerId}` },
    signal: AbortSignal.timeout(5000),
  });
  if (res.status !== 200) throw new Error(`Hex fetch failed: HTTP ${res.status}`);
  const body: unknown = await res.json();
  if (!Array.isArray(body)) throw new Error('Hex fetch failed: body is not an array');
  return body as HexState[];
}
