import { useEffect, useState } from 'react';
import { query, request, useApi, utcDay } from './api';
import type { Case, DeadLetter, Dominance, Proposal, Quality, Score } from './types';
import { colors, teams } from './types';
import { Feedback, Pager, percent, Status } from './ui';

type Props = { token: string; revision: number; refresh: () => void };

export function Leaderboards({ token, revision }: Props) {
  const [tab, setTab] = useState<'teams' | 'players'>('teams');
  const [limit, setLimit] = useState(25);
  const rows = useApi<Score[]>(query('leaderboards/' + tab, tab === 'players' ? { limit } : {}), token, revision);
  return <section className="panel">
    <div className="tabs">
      <button type="button" aria-pressed={tab === 'teams'} onClick={() => setTab('teams')}>Teams</button>
      <button type="button" aria-pressed={tab === 'players'} onClick={() => setTab('players')}>Players</button>
    </div>
    {tab === 'players' && <div className="filters"><label>Show<select value={limit}
        onChange={event => setLimit(Number(event.target.value))}><option>25</option><option>50</option><option>100</option></select></label></div>}
    <Feedback {...rows} empty={!rows.data?.length}>
      <table><thead><tr><th>Rank</th><th>{tab === 'teams' ? 'Team' : 'Player'}</th>
        <th>{tab === 'teams' ? 'Points' : 'Captures contributed'}</th></tr></thead>
      <tbody>{rows.data?.map(row => <tr key={row.id}><td>{row.rank}</td><td>
        {tab === 'teams' && <i className="team-dot" style={{ background: colors[row.id as keyof typeof colors] }} />}
        {row.id}</td><td>{row.score.toLocaleString()}</td></tr>)}</tbody></table>
    </Feedback>
  </section>;
}

export function Moderation(props: Props) {
  const [tab, setTab] = useState<'cases' | 'proposals'>('cases');
  return <section className="panel">
    <div className="tabs"><button type="button" aria-pressed={tab === 'cases'} onClick={() => setTab('cases')}>Suspicion cases</button>
      <button type="button" aria-pressed={tab === 'proposals'} onClick={() => setTab('proposals')}>Proposals</button></div>
    {!props.token ? <p className="feedback">Sign in with a moderator access token to view moderation records.</p>
      : tab === 'cases' ? <Cases {...props} /> : <Proposals {...props} />}
  </section>;
}

function Cases({ token, revision }: Props) {
  const [day, setDay] = useState(utcDay);
  const [score, setScore] = useState(0);
  const [offset, setOffset] = useState(0);
  const [selected, select] = useState('');
  const rows = useApi<Case[]>(query('cases', { day, minScore: score, offset }), token, revision);
  return <>
    <form className="filters" onSubmit={event => {
      event.preventDefault();
      const form = new FormData(event.currentTarget);
      setDay(String(form.get('day'))); setScore(Number(form.get('score'))); setOffset(0); select('');
    }}>
      <label>Day (UTC)<input required name="day" type="date" defaultValue={day} /></label>
      <label>Minimum score<input name="score" required type="number" min="0" max="1" step="0.01" defaultValue={score} /></label>
      <button type="submit">Apply filters</button>
    </form>
    <Feedback {...rows} empty={!rows.data?.length}>
      <div className="table-scroll"><table><thead><tr><th>Case</th><th>Player</th><th>Detector score</th><th>Rules</th></tr></thead><tbody>
        {rows.data?.map(row => <tr key={row.caseId}>
          <td><button className="link" type="button" onClick={() => select(row.caseId)}>{row.caseId}</button></td>
          <td>{row.playerId}</td><td>{percent(row.modelScore)}</td><td>{row.ruleHits.join(', ')}</td>
        </tr>)}
      </tbody></table></div>
    </Feedback>
    <Pager offset={offset} hasNext={rows.data?.length === 50} onChange={setOffset} />
    {selected && <CaseEvidence id={selected} token={token} revision={revision} />}
  </>;
}

function CaseEvidence({ id, token, revision }: { id: string; token: string; revision: number }) {
  const detail = useApi<Case>(query('cases/' + encodeURIComponent(id)), token, revision);
  return <div className="detail-section"><h3>Case evidence</h3>
    <Feedback {...detail} empty={!detail.data}>
      {detail.data && <>
        <b>{detail.data.caseId}</b>
        <p>Detector score {percent(detail.data.modelScore)}</p>
        <p>{detail.data.featureSummary || 'No feature summary.'}</p>
        <ul>{detail.data.evidenceIds.map(id => <li key={id} className="mono">{id}</li>)}</ul>
      </>}
    </Feedback>
  </div>;
}

function Proposals({ token, revision, refresh }: Props) {
  const proposalsEnabled = import.meta.env.VITE_LEDGER_PROPOSALS === 'true';
  const [status, setStatus] = useState('');
  const [offset, setOffset] = useState(0);
  const [evidence, selectEvidence] = useState('');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [decided, setDecided] = useState<string[]>([]);
  const rows = useApi<Proposal[]>(query('proposals', { status, offset }), token, revision);
  const quality = useDayQuality(rows.data, token, revision);

  async function decide(id: string, action: 'approve' | 'reject') {
    setBusy(true);
    setMessage('');
    try {
      await request('/ledger/v1/proposals/' + encodeURIComponent(id) + '/' + action, token, undefined, 'POST');
      setDecided(current => [...current, id]);
      setMessage('Decision submitted to the ledger. Waiting for the event projection.');
      refresh();
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Decision failed.');
    } finally { setBusy(false); }
  }

  return <>
    <div className="filters"><label>Status<select value={status} onChange={event => { setStatus(event.target.value); setOffset(0); }}>
      {['', 'PENDING', 'APPROVED', 'REJECTED', 'APPLIED', 'EXPIRED'].map(value => <option key={value} value={value}>{value || 'All'}</option>)}
    </select></label></div>
    {!proposalsEnabled && <p className="feedback">Ledger proposal actions are unavailable in this deployment.</p>}
    {message && <p className="feedback" role="status">{message}</p>}
    <Feedback {...rows} empty={!rows.data?.length}>
      <div className="table-scroll"><table><thead><tr><th>Proposal</th><th>Details</th><th>Status</th><th>Evidence</th><th>Detector quality</th>
        {proposalsEnabled && <th>Decision</th>}</tr></thead><tbody>
        {rows.data?.map(row => <tr key={row.proposalId}><td><strong>{(row.proposalType ?? 'Proposal').replaceAll('_', ' ')}</strong>
          <div className="mono">{row.proposalId}</div>
          {row.createdAt && <div>Created {new Date(row.createdAt).toLocaleString()}</div>}
          {row.rationale && <div>{row.rationale}</div>}</td>
          <td><ProposalDetails row={row} /></td>
          <td><Status value={row.status} />{row.outcome != null && <div>{typeof row.outcome === 'string' ? row.outcome : JSON.stringify(row.outcome)}</div>}</td>
          <td>{row.caseIds?.length ? <div className="actions">{row.caseIds.map(id =>
            <button type="button" key={id} className="link" onClick={() => selectEvidence(id)}>{id}</button>)}</div>
            : row.evidence?.length ? <div className="mono">{row.evidence.join(', ')}</div> : 'None'}</td>
          <td><DayQuality value={row.occurredAt ? quality[row.occurredAt.slice(0, 10)] : undefined} /></td>
          {proposalsEnabled && <td>{row.status === 'PENDING' && <div className="actions">
            <button type="button" disabled={busy || decided.includes(row.proposalId)} onClick={() => void decide(row.proposalId, 'approve')}>Approve</button>
            <button type="button" disabled={busy || decided.includes(row.proposalId)} onClick={() => void decide(row.proposalId, 'reject')}>Reject</button>
          </div>}</td>}</tr>)}
      </tbody></table></div>
    </Feedback>
    <Pager offset={offset} hasNext={rows.data?.length === 50} onChange={setOffset} />
    {evidence && <CaseEvidence id={evidence} token={token} revision={revision} />}
  </>;
}

/** The fields a moderator decides on, per proposal type (W4 takeover, section 3). */
function ProposalDetails({ row }: { row: Proposal }) {
  const hexes = row.hexes?.length ?? 0;
  switch (row.proposalType) {
    case 'SANCTION': return <span>{row.level} for {row.playerIds?.join(', ')}</span>;
    case 'CASE_DISMISSAL': return <span>Pattern {row.pattern}</span>;
    case 'CAPTURE_HOLD': return <span>Hold {row.playerId} for {row.minutes} min</span>;
    case 'DETECTOR_RULE': return <span>{row.rule} {row.parameter} to {row.newValue} in {row.zone ?? 'every zone'}</span>;
    case 'HEX_MASK': return <span>Mask {hexes} {hexes === 1 ? 'hex' : 'hexes'}, reason {row.reason}</span>;
    case 'HEX_WEIGHT': return <span>Weight {row.weight} on {hexes} {hexes === 1 ? 'hex' : 'hexes'} until {row.until ? new Date(row.until).toLocaleString() : 'None'}</span>;
    default: return <span>None</span>;
  }
}

/** Detector quality for the UTC day of each listed proposal, one request per distinct day. */
function useDayQuality(rows: Proposal[] | undefined, token: string, revision: number) {
  const [byDay, setByDay] = useState<Record<string, Quality | 'error'>>({});
  const days = [...new Set((rows ?? []).flatMap(row => row.occurredAt ? [row.occurredAt.slice(0, 10)] : []))].sort().join(',');
  useEffect(() => {
    if (!days) return;
    const controller = new AbortController();
    void Promise.all(days.split(',').map(day => request<Quality>(query('detector/quality', { from: day, to: day }), token, controller.signal)
      .then(value => [day, value] as const, () => [day, 'error'] as const)))
      .then(entries => { if (!controller.signal.aborted) setByDay(Object.fromEntries(entries)); });
    return () => controller.abort();
  }, [days, token, revision]);
  return byDay;
}

function DayQuality({ value }: { value: Quality | 'error' | undefined }) {
  if (value === undefined) return <span>Loading</span>;
  if (value === 'error') return <span>Unavailable</span>;
  if (!value.labeled) return <span>No labels for this day</span>;
  return <span>Precision {percent(value.precision)}, recall {percent(value.recall)}</span>;
}

export function Operations(props: Props) {
  const matchEnabled = import.meta.env.VITE_LEDGER_MATCH_CONTROL === 'true';
  const [tab, setTab] = useState<'metrics' | 'dlq' | 'match'>('metrics');
  return <section className="panel">
    <div className="tabs">
      <button type="button" aria-pressed={tab === 'metrics'} onClick={() => setTab('metrics')}>Statistics</button>
      <button type="button" aria-pressed={tab === 'dlq'} onClick={() => setTab('dlq')}>Dead letters</button>
      {matchEnabled && <button type="button" aria-pressed={tab === 'match'} onClick={() => setTab('match')}>Match control</button>}
    </div>
    {!props.token ? <p className="feedback">Sign in with a moderator access token to view operations.</p>
      : tab === 'metrics' ? <Metrics {...props} />
        : tab === 'dlq' ? <DeadLetters {...props} /> : <MatchControl token={props.token} />}
  </section>;
}

function Metrics({ token, revision }: Props) {
  const [range, setRange] = useState(() => ({ from: utcDay(), to: utcDay() }));
  const [offset, setOffset] = useState(0);
  const quality = useApi<Quality>(query('detector/quality', range), token, revision);
  const dominance = useApi<Dominance[]>(query('stats/dominance', { ...range, limit: 50, offset }), token, revision);
  return <>
    <form className="filters" onSubmit={event => {
      event.preventDefault();
      const form = new FormData(event.currentTarget);
      setRange({ from: String(form.get('from')), to: String(form.get('to')) }); setOffset(0);
    }}>
      <label>From (UTC)<input type="date" name="from" defaultValue={range.from} required /></label>
      <label>To (UTC)<input type="date" name="to" defaultValue={range.to} required /></label>
      <button type="submit">Apply dates</button>
    </form>
    <div className="detail-section"><h3>Detector quality</h3>
      <Feedback {...quality} empty={!quality.data}>
        {quality.data && <dl className="metrics"><div><dt>Precision</dt><dd>{percent(quality.data.precision)}</dd></div>
          <div><dt>Recall</dt><dd>{percent(quality.data.recall)}</dd></div>
          <div><dt>Labeled player-days</dt><dd>{quality.data.labeled}</dd></div>
          <div><dt>True / false positives</dt><dd>{quality.data.truePositives} / {quality.data.falsePositives}</dd></div>
          <div><dt>True / false negatives</dt><dd>{quality.data.trueNegatives} / {quality.data.falseNegatives}</dd></div></dl>}
      </Feedback>
      <h3>Hex dominance</h3>
      <Feedback {...dominance} empty={!dominance.data?.length}>
        <div className="table-scroll"><table><thead><tr><th>H3</th><th>Captures</th><th>Visits</th>{teams.map(team =>
          <th key={team}>{team}</th>)}</tr></thead><tbody>{dominance.data?.map(row =>
          <tr key={row.h3}><td className="mono">{row.h3}</td><td>{row.captures}</td><td>{row.visits}</td>
            {teams.map(team => <td key={team}>{percent(row.timeShare[team] ?? null)}</td>)}</tr>)}</tbody></table></div>
      </Feedback>
      <Pager offset={offset} hasNext={dominance.data?.length === 50} onChange={setOffset} />
    </div>
  </>;
}

function DeadLetters({ token, revision }: Props) {
  const [offset, setOffset] = useState(0);
  const rows = useApi<DeadLetter[]>(query('dlq', { offset }), token, revision);
  return <>
    <Feedback {...rows} empty={!rows.data?.length}>
      <div className="table-scroll"><table><thead><tr><th>Topic</th><th>Received</th><th>Key</th><th>Record</th></tr></thead>
        <tbody>{rows.data?.map(row => <tr key={row.id}><td>{row.topic}</td>
          <td>{new Date(row.receivedAt).toLocaleString()}</td><td>{row.key || 'None'}</td>
          <td><details><summary>Payload</summary>{row.error && <p>{row.error}</p>}<pre>{row.payload || 'Empty payload'}</pre></details></td>
        </tr>)}</tbody></table></div>
    </Feedback>
    <Pager offset={offset} hasNext={rows.data?.length === 50} onChange={setOffset} />
  </>;
}

function MatchControl({ token }: { token: string }) {
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  return <><form className="filters" onSubmit={async event => {
    event.preventDefault();
    const form = new FormData(event.currentTarget, (event.nativeEvent as SubmitEvent).submitter);
    setBusy(true); setMessage('');
    try {
      const id = encodeURIComponent(String(form.get('match')));
      const action = form.get('action') === 'stop' ? 'stop' : 'start';
      const match = await request<{ matchId: string; status: string; startedAt: string; stoppedAt: string | null }>(
        '/ledger/v1/matches/' + id + '/' + action, token, undefined, 'POST');
      setMessage(match.status === 'RUNNING' ? 'Match ' + match.matchId + ' is running since ' + new Date(match.startedAt).toLocaleString() + '.'
        : 'Match ' + match.matchId + ' stopped at ' + new Date(match.stoppedAt ?? '').toLocaleString() + '.');
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Match command failed.');
    } finally { setBusy(false); }
  }}>
    <label>Match ID<input name="match" required pattern="[A-Za-z0-9._:\\-]{1,180}" /></label>
    <button type="submit" name="action" value="start" disabled={busy}>Start match</button>
    <button type="submit" name="action" value="stop" disabled={busy}>Stop match</button>
  </form>{message && <p className="feedback" role="status">{message}</p>}</>;
}
