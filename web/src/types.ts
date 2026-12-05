export const teams = ['RED', 'BLUE', 'GREEN'] as const;
export type Team = typeof teams[number];
export const colors: Record<Team, string> = { RED: '#e15155', BLUE: '#3478dc', GREEN: '#129b76' };

export type Hex = {
  h3: string; ownerTeam: Team | null; ownerVersion: number; weight: number;
  masked: boolean; contested: boolean; progress: Partial<Record<Team, number>>;
};

export type Capture = {
  eventId: string; type: string; ledgerTs?: string; toTeam?: Team; reason?: string;
};

export type Score = { rank: number; id: string; score: number };
export type Case = {
  caseId: string; playerId: string; modelScore: number; ruleHits: string[];
  evidenceIds: string[]; featureSummary: string; day: string;
};
export type Proposal = {
  proposalId: string; status: string; rationale?: string; outcome: unknown;
  caseIds?: string[]; playerIds?: string[]; level?: string; occurredAt?: string; createdAt?: string | null;
  proposalType?: string; pattern?: string; playerId?: string; minutes?: number;
  rule?: string; parameter?: string; newValue?: number; zone?: string | null;
  hexes?: string[]; reason?: string; weight?: number; until?: string; evidence?: string[];
};
export type Run = {
  runId: string; status: string; dryRun: boolean; day: string; caseCount: number; summary: string; trigger?: string;
  clusters: { pattern: string; zone: string | null; caseIds: string[]; verdict: string; action: string; provider: string }[];
  proposals: { tool: string; dedupeKey: string; caseIds: string[]; rationale?: string | null }[];
  unclear: string[]; skipped: { dedupeKey: string; reason: string }[];
};
export type RunTrace = {
  runId: string;
  steps: { seq: number; kind: string; provider?: string; model?: string; latencyMs?: number | null; output?: unknown; error?: string | null }[];
};
export type Recap = {
  day: string; teams: { team: Team; points: number; hexesHeld: number }[];
  topPlayers: { playerId: string; captures: number }[];
  mostChangedHex: { h3: string; ownershipChanges: number } | null; approvedProposals: Record<string, number>;
};
export type DeadLetter = { id: string; topic: string; key?: string; receivedAt: string; payload?: string; error?: string };
export type Dominance = { h3: string; timeShare: Partial<Record<Team, number>>; visits: number; captures: number };
export type Quality = {
  labeled: number; precision: number | null; recall: number | null;
  truePositives: number; falsePositives: number; falseNegatives: number; trueNegatives: number;
};
