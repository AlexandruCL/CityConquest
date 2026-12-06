import { useState } from 'react';
import { query, request, useApi, utcDay } from './api';
import { colors } from './types';
import type { Recap, Run, RunTrace } from './types';
import { Feedback } from './ui';

type Loaded = { run: Run; trace: RunTrace; saved: boolean };

/** WK4-3: a dry run of the fair-play steward from the console, or the saved live run when the agent cannot run. */
export function AgentPanel() {
  const [day, setDay] = useState(utcDay);
  const [result, setResult] = useState<Loaded>();
  const [busy, setBusy] = useState<'' | 'run' | 'saved'>('');
  const [error, setError] = useState('');

  async function load(kind: 'run' | 'saved') {
    setBusy(kind); setError('');
    try {
      if (kind === 'run') {
        const run = await request<Run>('/agent/v1/runs', '', undefined, 'POST', { dryRun: true, day });
        const trace = await request<RunTrace>('/agent/v1/runs/' + encodeURIComponent(run.runId) + '/trace', '');
        setResult({ run, trace, saved: false });
      } else {
        const [run, trace] = await Promise.all([request<Run>('/demo/agent-run/run.json', ''),
          request<RunTrace>('/demo/agent-run/trace.json', '')]);
        setResult({ run, trace, saved: true });
      }
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'The agent request failed.');
    } finally { setBusy(''); }
  }

  return <section className="panel">
    <form className="filters" onSubmit={event => { event.preventDefault(); void load('run'); }}>
      <label>Day (UTC)<input type="date" required value={day} onChange={event => setDay(event.target.value)} /></label>
      <button type="submit" className="primary" disabled={busy !== ''}>Dry run</button>
      <button type="button" disabled={busy !== ''} onClick={() => void load('saved')}>Load saved run</button>
    </form>
    {busy === 'run' && <p className="feedback" role="status">Running the agent on {day}. A run with a live model can take a minute.</p>}
    {busy === 'saved' && <p className="feedback" role="status">Loading the saved run…</p>}
    {error && <p className="feedback error" role="alert">{error}</p>}
    {!busy && !error && !result && <p className="feedback" role="status">
      No run yet. A dry run reads the day's cases and shows what the agent would propose; it files nothing.</p>}
    {!busy && result && <RunView {...result} />}
  </section>;
}

function RunView({ run, trace, saved }: Loaded) {
  const diagnose = trace.steps.filter(step => step.kind === 'DIAGNOSE');
  return <div className="panel-body">
    <p className="run-summary">{run.summary}</p>
    <p className="source">{saved ? 'Saved live run' : 'Dry run'} {run.runId}, day {run.day}, {run.status}</p>
    <h3>Clusters</h3>
    {run.clusters.length ? <div className="table-scroll"><table><thead><tr><th>Pattern</th><th>Zone</th><th>Cases</th>
      <th>Verdict</th><th>Action</th><th>Model</th></tr></thead><tbody>
      {run.clusters.map((cluster, index) => <tr key={cluster.pattern + index}><td>{cluster.pattern}</td><td>{cluster.zone ?? 'None'}</td>
        <td>{cluster.caseIds.length}</td><td>{cluster.verdict}</td><td>{cluster.action}</td><td>{cluster.provider}</td></tr>)}
    </tbody></table></div> : <p className="feedback">No clusters: the day has no cases.</p>}
    <h3>Proposals</h3>
    {run.proposals.length ? <div className="table-scroll"><table><thead><tr><th>Tool</th><th>Dedupe key</th><th>Cases</th>
      <th>Rationale</th></tr></thead><tbody>
      {run.proposals.map(proposal => <tr key={proposal.dedupeKey}><td>{proposal.tool}</td><td className="mono">{proposal.dedupeKey}</td>
        <td>{proposal.caseIds.length}</td><td>{proposal.rationale ?? 'None'}</td></tr>)}
    </tbody></table></div> : <p className="feedback">The agent proposes nothing for this day.</p>}
    <h3>Skipped</h3>
    {run.skipped.length ? <ul>{run.skipped.map(skip => <li key={skip.dedupeKey}><span className="mono">{skip.dedupeKey}</span>: {skip.reason}</li>)}</ul>
      : <p className="feedback">Nothing skipped.</p>}
    <h3>Model calls</h3>
    {diagnose.length ? <div className="table-scroll"><table><thead><tr><th>Step</th><th>Provider</th><th>Latency</th>
      <th>Answer</th></tr></thead><tbody>
      {diagnose.map(step => <tr key={step.seq}><td>{step.seq}</td><td>{step.provider}{step.model ? ' (' + step.model + ')' : ''}</td>
        <td>{step.latencyMs == null ? 'None' : step.latencyMs + ' ms'}</td>
        <td>{step.error ? <span className="error">{step.error}</span> : <details><summary>Reply</summary>
          <pre>{typeof step.output === 'string' ? step.output : JSON.stringify(step.output, null, 2)}</pre></details>}</td></tr>)}
    </tbody></table></div> : <p className="feedback">No model calls in this run.</p>}
  </div>;
}

/** WK4-5.b: the recap of one UTC day from GET /v1/stats/recap. */
export function RecapPanel({ token, revision }: { token: string; revision: number }) {
  const [day, setDay] = useState(utcDay);
  const recap = useApi<Recap>(token ? query('stats/recap', { day }) : null, token, revision);
  if (!token) return <section className="panel"><p className="feedback">Sign in with a moderator access token to view the recap.</p></section>;
  const data = recap.data;
  const approvals = data ? Object.entries(data.approvedProposals) : [];
  return <section className="panel">
    <form className="filters" onSubmit={event => {
      event.preventDefault();
      setDay(String(new FormData(event.currentTarget).get('day')));
    }}>
      <label>Day (UTC)<input type="date" name="day" required defaultValue={day} /></label>
      <button type="submit">Show recap</button>
    </form>
    <Feedback {...recap} empty={!data}>
      {data && <div className="panel-body">
        <h3>Standings at the end of {data.day}</h3>
        <table><thead><tr><th>Team</th><th>Points</th><th>Hexes held</th></tr></thead><tbody>
          {data.teams.map(team => <tr key={team.team}><td><i className="team-dot" style={{ background: colors[team.team] }} />{team.team}</td>
            <td>{team.points.toLocaleString()}</td><td>{team.hexesHeld}</td></tr>)}
        </tbody></table>
        <h3>Top players by captures</h3>
        {data.topPlayers.length ? <table><thead><tr><th>Player</th><th>Captures</th></tr></thead><tbody>
          {data.topPlayers.map(player => <tr key={player.playerId}><td>{player.playerId}</td><td>{player.captures}</td></tr>)}
        </tbody></table> : <p className="feedback">No captures on this day.</p>}
        <h3>Most contested hex</h3>
        {data.mostChangedHex ? <p><span className="mono">{data.mostChangedHex.h3}</span> changed owner {data.mostChangedHex.ownershipChanges} times.</p>
          : <p className="feedback">No hex changed owner on this day.</p>}
        <h3>Proposals approved</h3>
        {approvals.length ? <ul>{approvals.map(([type, count]) => <li key={type}>{type.replaceAll('_', ' ')}: {count}</li>)}</ul>
          : <p className="feedback">No proposal was approved on this day.</p>}
      </div>}
    </Feedback>
  </section>;
}
