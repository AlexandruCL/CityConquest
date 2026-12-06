import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AgentPanel, RecapPanel } from './Agent';
import { Moderation, Operations } from './Panels';

const props = { token: 'test-moderator', revision: 0, refresh: vi.fn() };
const run = {
  runId: 'run_a', status: 'COMPLETED', dryRun: true, day: '2026-12-05', caseCount: 51, summary: '51 cases, 3 proposals, 5 unclear, 2 skipped',
  clusters: [{ pattern: 'TELEPORT_MOCK', zone: null, caseIds: ['c1', 'c2'], verdict: 'LIKELY_CHEATING', action: 'SANCTION', provider: 'gemini' }],
  proposals: [{ tool: 'propose_sanction', dedupeKey: 'sanction:TELEPORT_MOCK:2026-12-05', caseIds: ['c1', 'c2'], rationale: 'Teleports' }],
  unclear: [], skipped: [{ dedupeKey: 'mask:TRANSIT_PASSENGER@tram_corridor:2026-12-05', reason: 'tool not offered' }],
};
const trace = { runId: 'run_a', steps: [
  { seq: 1, kind: 'GATHER' },
  { seq: 5, kind: 'DIAGNOSE', provider: 'gemini', model: 'gemini-3.5-flash-lite', latencyMs: 812, output: { verdict: 'LIKELY_CHEATING' }, error: null },
] };

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
});

describe('agent panel', () => {
  it('shows the empty state before any run', () => {
    render(<AgentPanel />);
    expect(screen.getByRole('status').textContent).toContain('No run yet');
  });

  it('shows the loading state, then the dry run with its model calls', async () => {
    let respond!: (response: Response) => void;
    const fetcher = vi.fn().mockReturnValueOnce(new Promise<Response>(resolve => { respond = resolve; }))
      .mockResolvedValueOnce(Response.json(trace));
    vi.stubGlobal('fetch', fetcher);
    render(<AgentPanel />);
    fireEvent.change(screen.getByLabelText('Day (UTC)'), { target: { value: '2026-12-05' } });
    fireEvent.click(screen.getByRole('button', { name: 'Dry run' }));
    expect(screen.getByRole('status').textContent).toContain('Running the agent on 2026-12-05');
    respond(Response.json(run, { status: 201 }));
    expect(await screen.findByText('51 cases, 3 proposals, 5 unclear, 2 skipped')).toBeTruthy();
    expect(fetcher.mock.calls[0]).toEqual(['/agent/v1/runs', expect.objectContaining({
      method: 'POST', body: JSON.stringify({ dryRun: true, day: '2026-12-05' }) })]);
    expect(fetcher.mock.calls[1][0]).toBe('/agent/v1/runs/run_a/trace');
    expect(screen.getByText('TELEPORT_MOCK')).toBeTruthy();
    expect(screen.getByText('sanction:TELEPORT_MOCK:2026-12-05')).toBeTruthy();
    expect(screen.getByText(/tool not offered/)).toBeTruthy();
    expect(screen.getByText('gemini (gemini-3.5-flash-lite)')).toBeTruthy();
    expect(screen.queryByText('GATHER')).toBeNull();
  });

  it('shows the error state when the agent refuses the run', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json({ detail: 'Another run is in progress' }, { status: 409 })));
    render(<AgentPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Dry run' }));
    expect((await screen.findByRole('alert')).textContent).toBe('Another run is in progress');
  });

  it('loads the saved run from the console files', async () => {
    const fetcher = vi.fn((url: string) => Promise.resolve(Response.json(url.endsWith('run.json') ? run : trace)));
    vi.stubGlobal('fetch', fetcher);
    render(<AgentPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Load saved run' }));
    expect(await screen.findByText(/Saved live run run_a/)).toBeTruthy();
    expect(fetcher.mock.calls.map(call => call[0]).sort()).toEqual(['/demo/agent-run/run.json', '/demo/agent-run/trace.json']);
  });
});

describe('match recap panel', () => {
  const recap = {
    day: '2026-12-05', teams: [{ team: 'BLUE', points: 2.5, hexesHeld: 2 }, { team: 'GREEN', points: 0, hexesHeld: 0 },
      { team: 'RED', points: 6.5, hexesHeld: 1 }],
    topPlayers: [{ playerId: 'night_0001', captures: 4 }], mostChangedHex: { h3: '891ec2a1d23ffff', ownershipChanges: 3 },
    approvedProposals: { HEX_MASK: 1, SANCTION: 2 },
  };

  it('asks for a moderator token first', () => {
    render(<RecapPanel token="" revision={0} />);
    expect(screen.getByText(/Sign in with a moderator access token/)).toBeTruthy();
  });

  it('shows loading, then every recap number', async () => {
    let respond!: (response: Response) => void;
    const fetcher = vi.fn().mockReturnValueOnce(new Promise<Response>(resolve => { respond = resolve; }));
    vi.stubGlobal('fetch', fetcher);
    render(<RecapPanel {...props} />);
    expect(screen.getByRole('status').textContent).toContain('Loading');
    respond(Response.json(recap));
    expect(await screen.findByText('Standings at the end of 2026-12-05')).toBeTruthy();
    expect(screen.getByText((6.5).toLocaleString())).toBeTruthy();
    expect(screen.getByText('night_0001')).toBeTruthy();
    expect(screen.getByText(/changed owner 3 times/)).toBeTruthy();
    expect(screen.getByText('HEX MASK: 1')).toBeTruthy();
    expect(fetcher.mock.calls[0][0]).toMatch(/\/api\/v1\/stats\/recap\?day=\d{4}-\d{2}-\d{2}/);
  });

  it('says what is missing on a quiet day', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json({ ...recap, topPlayers: [], mostChangedHex: null, approvedProposals: {} })));
    render(<RecapPanel {...props} />);
    expect(await screen.findByText('No captures on this day.')).toBeTruthy();
    expect(screen.getByText('No hex changed owner on this day.')).toBeTruthy();
    expect(screen.getByText('No proposal was approved on this day.')).toBeTruthy();
  });

  it('shows the error state', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json({ detail: 'Query unavailable' }, { status: 503 })));
    render(<RecapPanel {...props} />);
    expect((await screen.findByRole('alert')).textContent).toBe('Query unavailable');
  });
});

describe('moderation queue fields', () => {
  const base = { status: 'PENDING', outcome: null, createdAt: '2026-12-05T04:01:00Z', rationale: 'Because' };
  it.each([
    [{ proposalType: 'SANCTION', level: 'SUSPEND_24H', playerIds: ['p1', 'p2'] }, 'SUSPEND_24H for p1, p2'],
    [{ proposalType: 'CASE_DISMISSAL', pattern: 'TRANSIT_PASSENGER' }, 'Pattern TRANSIT_PASSENGER'],
    [{ proposalType: 'CAPTURE_HOLD', playerId: 'night_0001', minutes: 10 }, 'Hold night_0001 for 10 min'],
    [{ proposalType: 'DETECTOR_RULE', rule: 'TELEPORT', parameter: 'accuracyGateM', newValue: 30, zone: 'old_town' },
      'TELEPORT accuracyGateM to 30 in old_town'],
    [{ proposalType: 'HEX_MASK', hexes: ['a', 'b', 'c'], reason: 'TRANSIT' }, 'Mask 3 hexes, reason TRANSIT'],
    [{ proposalType: 'HEX_WEIGHT', hexes: ['a'], weight: 0.5, until: '2027-02-01T00:00:00Z', evidence: ['case_x'] }, /Weight 0.5 on 1 hex until/],
  ])('shows the fields of %o', async (fields, text) => {
    const fetcher = vi.fn((url: string) => Promise.resolve(Response.json(
      url.includes('/proposals') ? [{ proposalId: 'prop_a', ...base, ...fields }]
        : url.includes('/detector/quality') ? { labeled: 0 } : [])));
    vi.stubGlobal('fetch', fetcher);
    render(<Moderation {...props} />);
    await screen.findByText('No records found.');
    fireEvent.click(screen.getByRole('button', { name: 'Proposals' }));
    expect(await screen.findByText(text)).toBeTruthy();
    expect(screen.getByText(fields.proposalType.replaceAll('_', ' '))).toBeTruthy();
    expect(screen.getByText(/^Created /)).toBeTruthy();
    expect(screen.getByText('Because')).toBeTruthy();
  });
});

describe('match control', () => {
  it('starts a match and shows the ledger answer', async () => {
    vi.stubEnv('VITE_LEDGER_MATCH_CONTROL', 'true');
    // a fresh Response per call: the Statistics tab reads its own answers first
    const fetcher = vi.fn(() => Promise.resolve(Response.json({ matchId: 'demo-1', status: 'RUNNING', startedAt: '2026-12-06T10:00:00Z', stoppedAt: null })));
    vi.stubGlobal('fetch', fetcher);
    render(<Operations {...props} token="dev-admin" />);
    fireEvent.click(screen.getByRole('button', { name: 'Match control' }));
    fireEvent.change(screen.getByLabelText('Match ID'), { target: { value: 'demo-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Start match' }));
    expect(await screen.findByText(/Match demo-1 is running since/)).toBeTruthy();
    expect(fetcher.mock.calls.map(call => (call as unknown[])[0])).toContain('/ledger/v1/matches/demo-1/start');
  });
});
