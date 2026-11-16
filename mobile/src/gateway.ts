import type { Fix, HexProgress } from './types';

export type GatewayHandlers = { onStatus(connected: boolean): void; onHexProgress(frame: HexProgress): void };

const RETRY_MS = 5000;

export function connectGateway(
  url: string,
  playerId: string,
  handlers: GatewayHandlers,
  WebSocketImpl: typeof WebSocket = WebSocket,
): { sendPosition(fix: Fix): void; close(): void } {
  let ws: WebSocket | null = null;
  let welcomed = false;
  let closed = false;
  let retry: ReturnType<typeof setTimeout> | undefined;
  let deviceSeq = 1;

  function open() {
    const socket = new WebSocketImpl(url);
    ws = socket;
    let lost = false;
    const lose = () => {
      if (lost) return;
      lost = true;
      if (ws === socket) {
        ws = null;
        welcomed = false;
      }
      if (closed) return;
      handlers.onStatus(false);
      retry = setTimeout(open, RETRY_MS);
    };
    socket.onopen = () => socket.send(JSON.stringify({ type: 'hello', playerId, lastDeviceSeq: 0 }));
    socket.onclose = lose;
    socket.onerror = lose;
    socket.onmessage = (e) => {
      let frame: { type?: string };
      try {
        frame = JSON.parse(String(e.data));
      } catch {
        console.warn('gateway: frame is not JSON');
        return;
      }
      if (frame?.type === 'welcome') {
        welcomed = true;
        handlers.onStatus(true);
      } else if (frame?.type === 'hexProgress') {
        handlers.onHexProgress(frame as HexProgress);
      } else {
        console.warn('gateway: ignored frame', frame?.type);
      }
    };
  }

  open();

  return {
    sendPosition(fix) {
      if (!ws || !welcomed || ws.readyState !== 1) return;
      ws.send(
        JSON.stringify({
          type: 'position',
          deviceSeq: deviceSeq++,
          lat: fix.lat,
          lon: fix.lon,
          accuracyM: fix.accuracyM,
          speedKmh: Number.isFinite(fix.speedKmh) && fix.speedKmh > 0 ? fix.speedKmh : 0,
          steps: 0,
          mockFlag: fix.mockFlag,
          deviceTs: new Date().toISOString(),
        }),
      );
    },
    close() {
      closed = true;
      clearTimeout(retry);
      const socket = ws;
      ws = null;
      socket?.close();
    },
  };
}
