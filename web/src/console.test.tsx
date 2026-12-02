import { cleanup, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { extractEvents, useStream } from './api';
import { features } from './LiveMap';
import { Leaderboards, Moderation } from './Panels';
import type { Hex } from './types';

const props = { token: 'test-moderator', revision: 0, refresh: vi.fn() };

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
  props.refresh.mockClear();
});

describe('console', () => {
  it('shows loading and displays scores fetched from the API', async () => {
    let respond!: (response: Response) => void;
    const pending = new Promise<Response>(resolve => { respond = resolve; });
    const fetcher = vi.fn().mockReturnValueOnce(pending).mockResolvedValueOnce(Response.json([{ rank: 1, id: 'pl_a', score: 8 }]));
    vi.stubGlobal('fetch', fetcher);
    render(<Leaderboards {...props} />);
    expect(screen.getByRole('status').textContent).toContain('Loading');
    respond(Response.json([{ rank: 1, id: 'RED', score: 42 }]));
    expect(await screen.findByText('42')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Players' }));
    expect(await screen.findByText('pl_a')).toBeTruthy();
    expect(fetcher.mock.calls[1][0]).toContain('/api/v1/leaderboards/players?limit=25');
  });

  it('loads case evidence from the selected case endpoint', async () => {
    const record = { caseId: 'case_a', playerId: 'pl_a', modelScore: 0.91, ruleHits: ['MOCK_FLAG'],
      evidenceIds: ['pos_a'], featureSummary: 'Device mock flag', day: '2026-11-18' };
    const fetcher = vi.fn().mockResolvedValueOnce(Response.json([record])).mockResolvedValueOnce(Response.json(record));
    vi.stubGlobal('fetch', fetcher);
    render(<Moderation {...props} />);
    fireEvent.click(await screen.findByRole('button', { name: 'case_a' }));
    expect(await screen.findByText('Device mock flag')).toBeTruthy();
    expect(screen.getByText('pos_a')).toBeTruthy();
    expect(fetcher.mock.calls[1][0]).toContain('/api/v1/cases/case_a');
  });

  it.each(['Approve', 'Reject'])('sends %s to the ledger and waits for its event', async action => {
    vi.stubEnv('VITE_LEDGER_PROPOSALS', 'true');
    const fetcher = vi.fn().mockResolvedValueOnce(Response.json([]))
      .mockResolvedValueOnce(Response.json([{ proposalId: 'prop_a', status: 'PENDING', outcome: null }]))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetcher);
    render(<Moderation {...props} />);
    await screen.findByText('No records found.');
    fireEvent.click(screen.getByRole('button', { name: 'Proposals' }));
    fireEvent.click(await screen.findByRole('button', { name: action }));
    expect(await screen.findByText(/Decision submitted to the ledger/)).toBeTruthy();
    expect(fetcher.mock.calls[2]).toEqual([
      '/ledger/v1/proposals/prop_a/' + action.toLowerCase(),
      expect.objectContaining({ method: 'POST', headers: { Authorization: 'Bearer test-moderator' } }),
    ]);
    expect(props.refresh).toHaveBeenCalledOnce();
  });

  it('shows the detector quality of each proposal day next to the proposal', async () => {
    const fetcher = vi.fn((url: string) => Promise.resolve(Response.json(
      url.includes('/detector/quality') ? { labeled: 100, precision: 0.875, recall: 1, truePositives: 7, falsePositives: 1, falseNegatives: 0, trueNegatives: 92 }
        : url.includes('/proposals') ? [{ proposalId: 'prop_a', status: 'PENDING', outcome: null, occurredAt: '2026-12-02T19:05:00Z' }]
          : [])));
    vi.stubGlobal('fetch', fetcher);
    render(<Moderation {...props} />);
    await screen.findByText('No records found.');
    fireEvent.click(screen.getByRole('button', { name: 'Proposals' }));
    expect(await screen.findByText(/Precision 87\.5%, recall 100/)).toBeTruthy();
    expect(fetcher.mock.calls.map(call => call[0])).toContainEqual(expect.stringMatching(/detector\/quality\?from=2026-12-02&to=2026-12-02/));
  });

  it('reports API errors', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json({ detail: 'Query unavailable' }, { status: 503 })));
    render(<Leaderboards {...props} />);
    expect((await screen.findByRole('alert')).textContent).toBe('Query unavailable');
  });

  it('builds closed map polygons with ownership and contested styling', () => {
    const hex: Hex = { h3: '891e1928ecfffff', ownerTeam: 'BLUE', ownerVersion: 3, weight: 1, masked: false,
      progress: { RED: 20 }, contested: true };
    const [item] = features([hex]).features;
    const [boundary] = item.geometry.coordinates;
    expect(boundary).toHaveLength(7);
    expect(boundary[0]).toEqual(boundary.at(-1));
    expect(item.properties).toMatchObject({ id: hex.h3, fill: '#3478dc', width: 3 });
  });

  it('consumes SSE, refreshes snapshots, and enters reconnecting on disconnect', async () => {
    let events!: ReadableStreamDefaultController<Uint8Array>;
    const body = new ReadableStream<Uint8Array>({ start(controller) { events = controller; } });
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(body, { headers: { 'Content-Type': 'text/event-stream' } })));
    const { result } = renderHook(() => useStream('test-moderator'));
    await waitFor(() => expect(result.current.state).toBe('Connected'));
    events.enqueue(new TextEncoder().encode('event: hexes\ndata: {"id":"891e1928ecfffff"}\n\n'));
    await waitFor(() => expect(result.current.revision).toBe(1), { timeout: 2000 });
    events.close();
    await waitFor(() => expect(result.current.state).toBe('Reconnecting'));
  });

  it('keeps incomplete SSE frames for the next chunk', () => {
    const { events, rest } = extractEvents('event: refresh\r\ndata: {}\r\n\r\nevent: hex');
    expect(events).toEqual(['refresh']);
    expect(extractEvents(rest + 'es\ndata: {}\n\n').events).toEqual(['hexes']);
  });
});
