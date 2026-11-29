// Live data for the portal's pages: what the hub, Git and the clusters say changes all the time
// (builds finish, Flux applies a merge, a binding becomes Ready, an alert fires), so every view
// refreshes itself instead of waiting for a page reload.
//
// Two ways: the backend pushes a notice when something changes (it watches the hubs and Git), and
// every view also polls, slowly while notices arrive and faster when they do not.
import { DependencyList, useEffect, useRef, useSyncExternalStore } from 'react';
import { useAsyncRetry } from 'react-use';

/** How often a view refreshes by default, in milliseconds, when no notices arrive. */
export const LIVE_INTERVAL = 8000;

/** How often a view refreshes by default while the backend pushes notices: only a safety net. */
export const PUSHED_INTERVAL = 30000;

const REFRESH = 'ssp:refresh';

/**
 * Asks every live view on the page to refresh now. Actions call it: right away, and again a little
 * later, since what they change (a pull request, a build) takes a moment to show on the hub.
 */
export function refreshAll(later: number[] = [3000, 10000]) {
  if (typeof window === 'undefined') return;
  window.dispatchEvent(new Event(REFRESH));
  for (const ms of later) window.setTimeout(() => window.dispatchEvent(new Event(REFRESH)), ms);
}

// ---- Notices pushed by the backend -------------------------------------------------------------

/** A change the backend saw (see the backend's events.ts). */
export type Notice = { source: string; kind: string; type: string; namespace?: string; name?: string; application?: string; module?: string };

/** One server-sent event. */
export type StreamEvent = { event: string; data: string };

/** Splits a server-sent events buffer into complete events and the incomplete rest. */
export function parseEvents(buffer: string): { events: StreamEvent[]; rest: string } {
  const parts = buffer.replace(/\r\n/g, '\n').split('\n\n');
  const rest = parts.pop() ?? '';
  const events: StreamEvent[] = [];
  for (const part of parts) {
    let event = 'message';
    const data: string[] = [];
    for (const line of part.split('\n')) {
      if (!line || line.startsWith(':')) continue;
      const i = line.indexOf(':');
      const field = i < 0 ? line : line.substring(0, i);
      const value = i < 0 ? '' : line.substring(i + 1).replace(/^ /, '');
      if (field === 'event') event = value;
      else if (field === 'data') data.push(value);
    }
    if (data.length || event !== 'message') events.push({ event, data: data.join('\n') });
  }
  return { events, rest };
}

let pushed = false;
const pushListeners = new Set<() => void>();
function setPushed(v: boolean) {
  if (pushed === v) return;
  pushed = v;
  pushListeners.forEach(l => l());
}
const subscribePushed = (l: () => void) => {
  pushListeners.add(l);
  return () => {
    pushListeners.delete(l);
  };
};

/** Whether notices arrive from the backend right now. */
export function usePushed(): boolean {
  return useSyncExternalStore(subscribePushed, () => pushed, () => false);
}

/** The most recent notices, for whoever wants to look (the header's indicator). */
export const NOTICE_EVENT = 'ssp:notices';

/**
 * Refreshes once for a burst of notices: at once, then at most once a second while they keep
 * coming (a merge changes many objects within a few seconds).
 */
export function throttled(fn: () => void, ms = 1000): () => void {
  let last = 0;
  let timer: number | undefined;
  return () => {
    const wait = last + ms - Date.now();
    if (wait <= 0) {
      last = Date.now();
      fn();
    } else if (timer === undefined) {
      timer = window.setTimeout(() => {
        timer = undefined;
        last = Date.now();
        fn();
      }, wait);
    }
  };
}

/** Opens the notice stream; resolves when it closes. */
export type OpenStream = (signal: AbortSignal) => Promise<Response>;

/**
 * Keeps the notice stream open for as long as the portal is open (one per browser tab): each batch
 * of notices refreshes the live views; when the stream breaks, views poll faster until it is back.
 */
export function connectNotices(open: OpenStream): () => void {
  const abort = new AbortController();
  const refresh = throttled(() => window.dispatchEvent(new Event(REFRESH)));
  let failures = 0;
  const run = async () => {
    while (!abort.signal.aborted) {
      try {
        const res = await open(abort.signal);
        if (res.status === 204) return; // the backend does not push notices: poll
        if (!res.ok || !res.body) throw new Error(`notice stream: ${res.status}`);
        const reader = res.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';
        for (;;) {
          const { done, value } = await reader.read();
          if (done) break;
          const { events, rest } = parseEvents(buffer + decoder.decode(value, { stream: true }));
          buffer = rest;
          for (const e of events) {
            if (e.event === 'hello') {
              failures = 0;
              setPushed(true);
              refresh(); // anything missed while the stream was down
            } else if (e.event === 'notices') {
              try {
                window.dispatchEvent(new CustomEvent(NOTICE_EVENT, { detail: JSON.parse(e.data) as Notice[] }));
              } catch {
                // a notice we cannot read still means something changed
              }
              refresh();
            }
          }
        }
      } catch {
        // retried below
      }
      setPushed(false);
      if (abort.signal.aborted) return;
      failures++;
      await new Promise(r => window.setTimeout(r, Math.min(30000, 1000 * 2 ** Math.min(failures, 5))));
    }
  };
  void run();
  return () => {
    abort.abort();
    setPushed(false);
  };
}

/** Connects the page to the backend's notices while it is mounted (the portal's router uses it). */
export function useNotices(open: OpenStream) {
  const ref = useRef(open);
  ref.current = open;
  useEffect(() => connectNotices(signal => ref.current(signal)), []);
}

// ---- Live views -----------------------------------------------------------------------------------

export type Live<T> = {
  value?: T;
  /** Only on the first load: later refreshes keep showing the data they replace. */
  loading: boolean;
  /** Only when there is nothing to show: a failed refresh keeps the last good data. */
  error?: Error;
  /** The last refresh failed; the data shown is from before. */
  stale: boolean;
  retry: () => void;
};

/**
 * Like react-use's useAsync, but live: it refreshes every {@code intervalMs} while the browser tab
 * is visible (null: never on its own), at once when the tab becomes visible again, whenever the
 * backend says something changed, and whenever {@link refreshAll} is called. With the default
 * interval, it polls only every {@link PUSHED_INTERVAL} while notices arrive. Refreshes do not flicker: the previous value stays until the new
 * one arrives.
 */
export function useLive<T>(fn: () => Promise<T>, deps: DependencyList = [], intervalMs: number | null = LIVE_INTERVAL): Live<T> {
  const key = JSON.stringify(deps.map(d => (typeof d === 'object' || typeof d === 'function' ? typeof d : d)));
  // Each result carries the inputs it was loaded for, so a value is never shown for other inputs
  // (react-use still holds the old inputs' value for a moment after they change).
  const state = useAsyncRetry(async () => ({ key, value: await fn() }), deps);
  const last = useRef<{ value?: T; key: string }>({ key: '' });
  if (last.current.key !== key) last.current = { key };
  if (!state.loading && !state.error && state.value && state.value.key === key) last.current.value = state.value.value;
  const retry = useRef(state.retry);
  retry.current = state.retry;
  const isPushed = usePushed();
  const every = intervalMs === LIVE_INTERVAL && isPushed ? PUSHED_INTERVAL : intervalMs;

  useEffect(() => {
    if (typeof window === 'undefined') return undefined;
    const visible = () => typeof document === 'undefined' || document.visibilityState !== 'hidden';
    const refresh = () => {
      if (visible()) retry.current();
    };
    const timer = every ? window.setInterval(refresh, every) : undefined;
    const onVisible = () => visible() && retry.current();
    window.addEventListener(REFRESH, refresh);
    window.addEventListener('focus', refresh);
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      if (timer) window.clearInterval(timer);
      window.removeEventListener(REFRESH, refresh);
      window.removeEventListener('focus', refresh);
      document.removeEventListener('visibilitychange', onVisible);
    };
  }, [every]);

  const value = last.current.value;
  return {
    value,
    // New inputs count as loading until their own result arrives (no flash of "nothing here").
    loading: value === undefined && !state.error && (state.loading || state.value?.key !== key),
    error: value === undefined ? state.error : undefined,
    stale: !!state.error && value !== undefined,
    retry: state.retry,
  };
}
