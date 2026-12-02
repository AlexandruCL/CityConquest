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
  caseIds?: string[]; playerIds?: string[]; level?: string; occurredAt?: string;
};
export type DeadLetter = { id: string; topic: string; key?: string; receivedAt: string; payload?: string; error?: string };
export type Dominance = { h3: string; timeShare: Partial<Record<Team, number>>; visits: number; captures: number };
export type Quality = {
  labeled: number; precision: number | null; recall: number | null;
  truePositives: number; falsePositives: number; falseNegatives: number; trueNegatives: number;
};
