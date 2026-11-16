import http from 'node:http';
import { pathToFileURL } from 'node:url';
import { WebSocketServer } from 'ws';
import { latLngToCell, polygonToCells } from 'h3-js';

const TEAMS = ['RED', 'BLUE', 'GREEN'];
const RES = 9;
const MAX_CELLS = 400;
const MAX_AREA_KM2 = 200; // cheap guard before polygonToCells; 400 cells are about 42 km2

const baseOwner = (h3) => ['RED', 'BLUE', 'GREEN', null][parseInt(h3.slice(6, 10), 16) % 4];

export function start({ playPort = 8082, queryPort = 8085, tickMs = 1000, team = 'BLUE' } = {}) {
  const captured = new Map(); // h3 -> { team, version }
  const owner = (h3) => captured.get(h3)?.team ?? baseOwner(h3);
  const conns = new Set();

  const wss = new WebSocketServer({ port: playPort });
  wss.on('connection', (ws) => {
    const c = { ws, playerId: null, cell: null, progress: 0 };
    conns.add(c);
    ws.on('close', () => conns.delete(c));
    ws.on('message', (raw) => {
      let m;
      try { m = JSON.parse(raw.toString()); } catch { return console.log('mock: ignored non-JSON frame'); }
      if (m?.type === 'hello' && typeof m.playerId === 'string') {
        c.playerId = m.playerId;
        ws.send(JSON.stringify({ type: 'welcome', playerId: m.playerId }));
      } else if (m?.type === 'position' && c.playerId && Number.isFinite(m.lat) && Number.isFinite(m.lon)) {
        const cell = latLngToCell(m.lat, m.lon, RES);
        if (cell !== c.cell) { c.cell = cell; c.progress = 0; }
      } else {
        console.log(`mock: ignored frame type=${m?.type} (hello=${!!c.playerId})`);
      }
    });
  });

  const timer = setInterval(() => {
    for (const c of conns) {
      if (!c.cell || c.ws.readyState !== 1) continue;
      c.progress += 10;
      if (c.progress >= 100) {
        captured.set(c.cell, { team, version: (captured.get(c.cell)?.version ?? 0) + 1 });
        c.progress = 0;
      }
      c.ws.send(JSON.stringify({
        type: 'hexProgress', h3: c.cell, owner: owner(c.cell), contested: false,
        progress: Object.fromEntries(TEAMS.map((t) => [t, t === team ? c.progress : 0])),
        presence: Object.fromEntries(TEAMS.map((t) => [t, t === team ? 1 : 0])),
      }));
    }
  }, tickMs);

  const send = (res, code, body) => {
    res.writeHead(code, { 'content-type': 'application/json' });
    res.end(JSON.stringify(body));
  };
  const api = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x');
    if (u.pathname === '/health') return send(res, 200, { status: 'UP' });
    if (u.pathname !== '/v1/hexes') return send(res, 404, { error: 'not found' });
    const b = (u.searchParams.get('bbox') ?? '').split(',').map(Number);
    const ok = b.length === 4 && b.every(Number.isFinite) && b[0] < b[2] && b[1] < b[3]
      && b[0] >= -180 && b[2] <= 180 && b[1] >= -90 && b[3] <= 90;
    if (!ok || u.searchParams.get('res') !== '9') return send(res, 400, { error: 'bad bbox or res' });
    const [x0, y0, x1, y1] = b;
    const km2 = (x1 - x0) * 111.32 * Math.cos(((y0 + y1) / 2) * Math.PI / 180) * (y1 - y0) * 110.57;
    if (km2 > MAX_AREA_KM2) return send(res, 400, { error: 'bbox too large' });
    const cells = polygonToCells([[y0, x0], [y1, x0], [y1, x1], [y0, x1]], RES);
    if (cells.length > MAX_CELLS) return send(res, 400, { error: 'bbox too large' });
    send(res, 200, cells.map((h3) => ({
      h3, ownerTeam: owner(h3), ownerVersion: captured.get(h3)?.version ?? 0, weight: 1, masked: false,
    })));
  });
  api.listen(queryPort);

  return () => {
    clearInterval(timer);
    for (const c of conns) c.ws.terminate();
    wss.close();
    api.close();
    api.closeAllConnections();
  };
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  const playPort = 8082, queryPort = 8085;
  start({ playPort, queryPort, tickMs: Number(process.env.MOCK_TICK_MS ?? 1000), team: process.env.MOCK_TEAM || 'BLUE' });
  console.log(`mock gateway: /play on ${playPort}, /v1/hexes on ${queryPort}`);
}
