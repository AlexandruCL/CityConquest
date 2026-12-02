export type TeamId = 'RED' | 'BLUE' | 'GREEN';
export type HexState = { h3: string; ownerTeam: TeamId | null; ownerVersion: number; weight: number; masked: boolean };
export type HexProgress = { type: 'hexProgress'; h3: string; owner: TeamId | null; contested: boolean;
  progress: Record<TeamId, number>; presence: Record<TeamId, number> };
export type Fix = { lat: number; lon: number; accuracyM: number; speedKmh: number; mockFlag: boolean };
export type Player = { playerId: string; handle: string; teamId: TeamId };
export type PlayAlert = { type: 'alert'; kind: 'SANCTIONED' | 'CAPTURE_REVERTED'; level?: string; endsAt?: string | null; h3?: string; owner?: TeamId | null };
export type Sanction = { level: 'WARN' | 'SUSPEND_24H' | 'SUSPEND_7D'; startsAt: string; endsAt: string | null; proposalId: string };
export type GatewayStatus = 'connecting' | 'connected' | 'disconnected';
