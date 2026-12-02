import { config } from './config';
import type { HexState, Player, Sanction, TeamId } from './types';

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

export async function fetchHexes(bbox: [number, number, number, number], playerId: string): Promise<HexState[]> {
  const res = await fetch(`${config.queryUrl}/v1/hexes?bbox=${bbox.join(',')}&res=9`, {
    headers: { Authorization: `Bearer dev-${playerId}` },
    signal: AbortSignal.timeout(5000),
  });
  if (res.status !== 200) throw new Error(`Hex fetch failed: HTTP ${res.status}`);
  const body: unknown = await res.json();
  if (!Array.isArray(body)) throw new Error('Hex fetch failed: body is not an array');
  return body as HexState[];
}

export async function joinPlayer(player: Player): Promise<Player> {
  const res = await fetch(`${config.ledgerUrl}/v1/players`, {
    method: 'POST',
    headers: { Authorization: `Bearer dev-${player.playerId}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ handle: player.handle, teamId: player.teamId }),
    signal: AbortSignal.timeout(5000),
  });
  if (res.status !== 201 && res.status !== 200) throw new ApiError(res.status, `Join failed: HTTP ${res.status}`);
  return player;
}

export async function fetchMe(playerId: string): Promise<{ player: Player; sanctions: Sanction[] }> {
  const res = await fetch(`${config.ledgerUrl}/v1/players/me`, {
    headers: { Authorization: `Bearer dev-${playerId}` },
    signal: AbortSignal.timeout(5000),
  });
  if (res.status !== 200) throw new ApiError(res.status, `Profile fetch failed: HTTP ${res.status}`);
  const b = (await res.json()) as { id: string; handle: string; teamId: Player['teamId']; sanctions?: Sanction[] };
  return { player: { playerId: b.id, handle: b.handle, teamId: b.teamId }, sanctions: b.sanctions ?? [] };
}

export type Rank = { rank: number; id: string; score: number };
export type Dominance = { h3: string; timeShare: Partial<Record<TeamId, number>>; captures: number; visits: number };

async function getJson<T>(url: string, playerId: string, what: string): Promise<T> {
  const res = await fetch(url, {
    headers: { Authorization: `Bearer dev-${playerId}` },
    signal: AbortSignal.timeout(5000),
  });
  if (res.status !== 200) throw new ApiError(res.status, `${what} failed: HTTP ${res.status}`);
  const body: unknown = await res.json();
  if (!Array.isArray(body)) throw new Error(`${what} failed: body is not an array`);
  return body as T;
}

export const fetchTeamRanks = (playerId: string) =>
  getJson<Rank[]>(`${config.queryUrl}/v1/leaderboards/teams`, playerId, 'Team ranks');

export const fetchDominance = (from: string, to: string, playerId: string) =>
  getJson<Dominance[]>(`${config.queryUrl}/v1/stats/dominance?from=${from}&to=${to}&limit=200`, playerId, 'Dominance');

export const fetchPlayerRanks = (playerId: string) =>
  getJson<Rank[]>(`${config.queryUrl}/v1/leaderboards/players?limit=200`, playerId, 'Player ranks');
