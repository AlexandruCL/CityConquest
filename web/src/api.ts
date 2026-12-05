import { useEffect, useState } from 'react';

export class ApiError extends Error {
  constructor(readonly status: number, message: string) { super(message); }
}

export async function request<T>(path: string, token: string, signal?: AbortSignal,
    method = 'GET', body?: unknown): Promise<T> {
  const headers: Record<string, string> = token ? { Authorization: 'Bearer ' + token } : {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetch(path, {
    method, signal, redirect: 'error', headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new ApiError(response.status, problem?.detail || (response.status === 401 || response.status === 403
      ? 'A moderator or administrator access token is required.' : 'Request failed (' + response.status + ').'));
  }
  if (method === 'GET') return response.json();
  // POST answers (match, run) carry JSON; a decision without a body reads as undefined
  return response.headers.get('Content-Type')?.includes('json') ? response.json() : undefined as T;
}

type Remote<T> = { data?: T; loading: boolean; error?: string };

export function useApi<T>(path: string | null, token: string, revision: number): Remote<T> {
  const [state, setState] = useState<Remote<T> & { path?: string; token?: string }>({ loading: false });
  useEffect(() => {
    if (!path) return;
    const controller = new AbortController();
    setState(current => ({ path, token, data: current.path === path && current.token === token ? current.data : undefined, loading: true }));
    request<T>(path, token, controller.signal)
      .then(data => { if (!controller.signal.aborted) setState({ path, token, data, loading: false }); })
      .catch((error: Error) => {
        if (!controller.signal.aborted) setState({ path, token, error: error.message, loading: false });
      });
    return () => controller.abort();
  }, [path, token, revision]);
  if (!path) return { loading: false };
  return state.path === path && state.token === token ? state : { loading: true };
}

export type StreamState = 'Sign in for live updates' | 'Connecting' | 'Connected' | 'Reconnecting' | 'Access denied';

export function extractEvents(buffer: string): { events: string[]; rest: string } {
  const frames = buffer.split(/\r?\n\r?\n/);
  const rest = frames.pop() ?? '';
  const events = frames.flatMap(frame => {
    const type = frame.split(/\r?\n/).find(line => line.startsWith('event:'));
    return type ? [type.slice(6).trim()] : [];
  });
  return { events, rest };
}

export function useStream(token: string) {
  const [state, setState] = useState<StreamState>('Sign in for live updates');
  const [revision, setRevision] = useState(0);
  useEffect(() => {
    if (!token) return;
    const connection = new AbortController();
    let retry: ReturnType<typeof setTimeout>;
    let invalidate: ReturnType<typeof setTimeout> | undefined;
    let attempt = 0;

    function refresh() {
      if (invalidate) return;
      invalidate = setTimeout(() => {
        invalidate = undefined;
        setRevision(value => value + 1);
      }, 750);
    }

    async function connect() {
      let reader: ReadableStreamDefaultReader<string> | undefined;
      const attemptController = new AbortController();
      let heartbeat: ReturnType<typeof setTimeout>;
      const armHeartbeat = () => {
        clearTimeout(heartbeat);
        heartbeat = setTimeout(() => attemptController.abort(), 35_000);
      };
      try {
        armHeartbeat();
        const response = await fetch('/api/v1/stream/console', {
          signal: AbortSignal.any([connection.signal, attemptController.signal]), redirect: 'error',
          headers: { Authorization: 'Bearer ' + token, Accept: 'text/event-stream' },
        });
        if (response.status === 401 || response.status === 403) {
          setState('Access denied');
          return;
        }
        if (!response.ok || !response.body || !response.headers.get('Content-Type')?.startsWith('text/event-stream')) {
          throw new Error('Stream unavailable');
        }
        setState('Connected');
        refresh();
        reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
        let buffer = '';
        while (!connection.signal.aborted) {
          const { value, done } = await reader.read();
          if (done) break;
          armHeartbeat();
          const { events, rest } = extractEvents(buffer + value);
          if (rest.length > 16_384) throw new Error('Invalid event stream');
          buffer = rest;
          if (events.length) {
            attempt = 0;
            refresh();
          }
        }
      } catch {
        // The same snapshot refresh runs when the connection returns.
      } finally {
        clearTimeout(heartbeat!);
        attemptController.abort();
        reader?.releaseLock();
      }

      if (!connection.signal.aborted) {
        setState('Reconnecting');
        retry = setTimeout(connect, Math.min(15_000, 1000 * 2 ** attempt++));
      }
    }

    setState('Connecting');
    void connect();
    return () => {
      connection.abort();
      clearTimeout(retry);
      clearTimeout(invalidate);
    };
  }, [token]);
  return { state: token ? state : 'Sign in for live updates', revision };
}

export const query = (path: string, params: Record<string, string | number> = {}) =>
  '/api/v1/' + path + '?' + new URLSearchParams(Object.fromEntries(Object.entries(params).map(([key, value]) => [key, String(value)])));

export const utcDay = () => new Date().toISOString().slice(0, 10);
