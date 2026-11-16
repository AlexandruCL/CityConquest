import type { TeamId } from './types';

// Expo inlines EXPO_PUBLIC_* only for literal property access, so each key is read by name.
function need(key: string, value: string | undefined): string {
  if (!value) throw new Error(`Missing app config: ${key}`);
  return value;
}

const teamId = need('EXPO_PUBLIC_TEAM_ID', process.env.EXPO_PUBLIC_TEAM_ID);
if (teamId !== 'RED' && teamId !== 'BLUE' && teamId !== 'GREEN') {
  throw new Error(`EXPO_PUBLIC_TEAM_ID must be RED, BLUE or GREEN, got "${teamId}"`);
}

export const config: { gatewayWsUrl: string; queryUrl: string; playerId: string; teamId: TeamId } = {
  gatewayWsUrl: need('EXPO_PUBLIC_GATEWAY_WS_URL', process.env.EXPO_PUBLIC_GATEWAY_WS_URL),
  queryUrl: need('EXPO_PUBLIC_QUERY_URL', process.env.EXPO_PUBLIC_QUERY_URL),
  playerId: need('EXPO_PUBLIC_PLAYER_ID', process.env.EXPO_PUBLIC_PLAYER_ID),
  teamId,
};
