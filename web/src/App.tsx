import { lazy, Suspense, useState } from 'react';
import { ChartNoAxesColumnIncreasing, Flag, Hexagon, Layers, ListChecks, Map, ShieldCheck } from 'lucide-react';
import { AgentPanel, RecapPanel } from './Agent';
import { useStream } from './api';
import { Leaderboards, Moderation, Operations } from './Panels';

const LiveMap = lazy(() => import('./LiveMap'));
const views = [
  { name: 'Live map', heading: 'Live city map', icon: Map },
  { name: 'Leaderboards', heading: 'Leaderboards', icon: ChartNoAxesColumnIncreasing },
  { name: 'Moderation', heading: 'Moderation', icon: ShieldCheck },
  { name: 'Operations', heading: 'Operations', icon: Layers },
  // the steward's run is a list of checks and proposals; the recap closes a match day
  { name: 'Agent', heading: 'Fair-play steward', icon: ListChecks },
  { name: 'Match recap', heading: 'Match recap', icon: Flag },
] as const;

export function App() {
  const [view, setView] = useState(0);
  const [token, setToken] = useState('');
  const [showAccess, setShowAccess] = useState(false);
  const [manual, setManual] = useState(0);
  const stream = useStream(token);
  const props = { token, revision: stream.revision + manual, refresh: () => setManual(value => value + 1) };

  return <div className="shell">
    <aside className="sidebar">
      <div className="brand"><Hexagon size={36} strokeWidth={1.8} aria-hidden />
        <div><strong>CityConquest</strong><span>Arena console</span></div>
      </div>
      <nav aria-label="Console">
        {views.map(({ name, icon: Icon }, index) =>
          <button type="button" key={name} aria-current={index === view ? 'page' : undefined}
              onClick={() => setView(index)}><Icon size={20} aria-hidden /><span>{name}</span></button>)}
      </nav>
      <div className="connection" role="status"><i className={stream.state === 'Connected' ? 'online' : ''} />
        {stream.state}</div>
    </aside>
    <main>
      <header className="page-title">
        <div><h1>{views[view].heading}</h1>{view === 0 && <p>Timișoara</p>}</div>
        <button type="button" aria-expanded={showAccess} onClick={() => setShowAccess(value => !value)}>
          {token ? 'Manage access' : 'Moderator access'}</button>
      </header>
      {showAccess && <form className="panel access" onSubmit={event => {
        event.preventDefault();
        const accessToken = new FormData(event.currentTarget).get('accessToken')?.toString().trim();
        if (accessToken) { setToken(accessToken); setShowAccess(false); }
      }}>
        <label>Access token<input name="accessToken" type="password" required autoComplete="off" /></label>
        <button type="submit" className="primary">Connect</button>
        {token && <button type="button" onClick={() => { setToken(''); setShowAccess(false); }}>Sign out</button>}
      </form>}
      {view === 0 && <Suspense fallback={<p className="feedback">Loading map…</p>}><LiveMap {...props} /></Suspense>}
      {view === 1 && <Leaderboards {...props} />}
      {view === 2 && <Moderation {...props} />}
      {view === 3 && <Operations {...props} />}
      {view === 4 && <AgentPanel />}
      {view === 5 && <RecapPanel {...props} />}
    </main>
  </div>;
}
