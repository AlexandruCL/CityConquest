import * as Network from 'expo-network';
import { loadDeviceSeq, saveDeviceSeq } from './storage';
import type { Fix, GatewayStatus, HexProgress, PlayAlert } from './types';

export type GatewayHandlers = { onStatus(status: GatewayStatus): void; onHexProgress(frame: HexProgress): void; onAlert(frame: PlayAlert): void };
export type GatewayDeps = {
  WebSocketImpl?: typeof WebSocket;
  random?: () => number;
  loadDeviceSeq?: () => Promise<number>;
  saveDeviceSeq?: (n: number) => Promise<void>;
  addNetworkListener?: (cb: (state: { isConnected?: boolean }) => void) => { remove(): void };
};

/** W3C trace context for one handshake (design §3.13): version 00, random trace and span IDs, sampled. */
export function newTraceparent(random: () => number = Math.random): string {
  const hex = (n: number) => {
    let s = '';
    while (s.length < n) s += Math.floor(random() * 16).toString(16);
    return /^0+$/.test(s) ? s.slice(0, -1) + '1' : s; // an all-zero ID is invalid
  };
  return `00-${hex(32)}-${hex(16)}-01`;
}

export const RECONNECT_MIN_S = 1;
export const RECONNECT_CAP_S = 30;

export function connectGateway(
  url: string,
  playerId: string,
  handlers: GatewayHandlers,
  deps: GatewayDeps = {},
): { sendPosition(fix: Fix, steps?: number): void; close(): void } {
  const WebSocketImpl = deps.WebSocketImpl ?? WebSocket;
  const random = deps.random ?? Math.random;
  const load = deps.loadDeviceSeq ?? loadDeviceSeq;
  const addNetworkListener = deps.addNetworkListener ?? Network.addNetworkStateListener;
  const save = deps.saveDeviceSeq ?? saveDeviceSeq;
  let ws: WebSocket | null = null;
  let welcomed = false;
  let closed = false;
  let retry: ReturnType<typeof setTimeout> | undefined;
  let attempt = 0;
  let stored = 0; // last deviceSeq sent or loaded
  let nextSeq = 1;
  let dropCurrent = () => {};

  function open() {
    // React Native's WebSocket takes handshake headers as its third argument; the gateway continues this trace
    const RNWebSocket = WebSocketImpl as unknown as new (url: string, protocols: null, options: { headers: Record<string, string> }) => WebSocket;
    const socket = new RNWebSocket(url, null, { headers: { traceparent: newTraceparent(random) } });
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
      handlers.onStatus('disconnected');
      retry = setTimeout(open, Math.round(1000 * (RECONNECT_MIN_S + random() * (Math.min(RECONNECT_CAP_S, 2 + attempt / 2) - RECONNECT_MIN_S))));
      attempt++;
    };
    dropCurrent = () => {
      socket.close();
      lose(); // an offline socket may not report its close for minutes
    };
    socket.onopen = async () => {
      try {
        stored = Math.max(stored, await load());
      } catch {
        console.warn('gateway: could not load deviceSeq');
      }
      if (ws === socket && socket.readyState === 1) {
        socket.send(JSON.stringify({ type: 'hello', playerId, lastDeviceSeq: stored }));
      }
    };
    socket.onclose = lose;
    socket.onerror = lose;
    socket.onmessage = (e) => {
      let frame: { type?: string; kind?: string; lastDeviceSeq?: number };
      try {
        frame = JSON.parse(String(e.data));
      } catch {
        console.warn('gateway: frame is not JSON');
        return;
      }
      if (frame?.type === 'welcome') {
        const server = typeof frame.lastDeviceSeq === 'number' ? frame.lastDeviceSeq : 0;
        nextSeq = Math.max(stored + 1, server + 1);
        attempt = 0;
        welcomed = true;
        handlers.onStatus('connected');
      } else if (frame?.type === 'hexProgress') {
        handlers.onHexProgress(frame as HexProgress);
      } else if (frame?.type === 'alert' && (frame.kind === 'SANCTIONED' || frame.kind === 'CAPTURE_REVERTED')) {
        handlers.onAlert(frame as PlayAlert);
      } else {
        console.warn('gateway: ignored frame', frame?.type);
      }
    };
  }

  const network = addNetworkListener((state) => {
    if (state.isConnected === false && ws) dropCurrent();
  });
  handlers.onStatus('connecting');
  open();

  return {
    sendPosition(fix, steps = 0) {
      if (!ws || !welcomed || ws.readyState !== 1) return;
      const deviceSeq = nextSeq++;
      stored = deviceSeq;
      save(deviceSeq).catch(() => console.warn('gateway: could not save deviceSeq'));
      ws.send(
        JSON.stringify({
          type: 'position',
          deviceSeq,
          lat: fix.lat,
          lon: fix.lon,
          accuracyM: fix.accuracyM,
          speedKmh: Number.isFinite(fix.speedKmh) && fix.speedKmh > 0 ? fix.speedKmh : 0,
          steps: Number.isFinite(steps) && steps > 0 ? Math.floor(steps) : 0,
          mockFlag: fix.mockFlag,
          deviceTs: new Date().toISOString(),
        }),
      );
    },
    close() {
      closed = true;
      network.remove();
      clearTimeout(retry);
      const socket = ws;
      ws = null;
      socket?.close();
    },
  };
}
