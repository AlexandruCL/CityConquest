import type { TeamId } from './types';

export const TEAM_COLOURS: Record<TeamId, string> = {
  RED: '#E53935',
  BLUE: '#1E88E5',
  GREEN: '#43A047',
};

/** Points are decimals since the ledger weights hexes (0.25 to 3): at most 2 decimals, never float noise. */
export const formatPoints = (score: number) => String(Math.round(score * 100) / 100);
