import { act, renderHook, waitFor } from '@testing-library/react';
import { connectNotices, LIVE_INTERVAL, parseEvents, refreshAll, useLive } from './live';

describe('useLive', () => {
  it('loads, refreshes without flicker, and keeps the last good value when a refresh fails', async () => {
    let n = 0;
    let fail = false;
    const fn = jest.fn(async () => {
      if (fail) throw new Error('hub unreachable');
      return ++n;
    });
    const { result } = renderHook(() => useLive(fn, [], null));
    expect(result.current.loading).toBe(true);
    await waitFor(() => expect(result.current.value).toBe(1));
    expect(result.current.loading).toBe(false);

    // A refresh: the old value stays while the new one loads, and loading stays false.
    act(() => refreshAll([]));
    expect(result.current.value).toBe(1);
    expect(result.current.loading).toBe(false);
    await waitFor(() => expect(result.current.value).toBe(2));

    // A failed refresh keeps the data and says it is stale instead of showing the error.
    fail = true;
    act(() => refreshAll([]));
    await waitFor(() => expect(result.current.stale).toBe(true));
    expect(result.current.value).toBe(2);
    expect(result.current.error).toBeUndefined();
  });

  it('refreshes on its own every interval', async () => {
    jest.useFakeTimers();
    try {
      let n = 0;
      const { result } = renderHook(() => useLive(async () => ++n, [], 1000));
      await waitFor(() => expect(result.current.value).toBe(1));
      await act(async () => {
        jest.advanceTimersByTime(1000);
      });
      await waitFor(() => expect(result.current.value).toBe(2));
    } finally {
      jest.useRealTimers();
    }
  });

  it('starts over for new inputs instead of showing the old inputs value', async () => {
    const { result, rerender } = renderHook(({ env }) => useLive(async () => `logs of ${env}`, [env], null), {
      initialProps: { env: 'dv' },
    });
    await waitFor(() => expect(result.current.value).toBe('logs of dv'));
    rerender({ env: 'te' });
    expect(result.current.value).toBeUndefined();
    await waitFor(() => expect(result.current.value).toBe('logs of te'));
  });
});

describe('parseEvents', () => {
  it('splits complete events and keeps the rest for later', () => {
    const { events, rest } = parseEvents('retry: 3000\nevent: hello\ndata: {}\n\n: ping\n\nevent: notices\ndata: [1]\n\nevent: noti');
    expect(events).toEqual([{ event: 'hello', data: '{}' }, { event: 'notices', data: '[1]' }]);
    expect(rest).toBe('event: noti');
  });
});

/** A response whose body delivers the given chunks, then stays open until aborted. */
function streamResponse(chunks: string[], signal: AbortSignal): Response {
  const enc = new TextEncoder();
  let i = 0;
  const body = {
    getReader: () => ({
      read: () =>
        i < chunks.length
          ? Promise.resolve({ done: false, value: enc.encode(chunks[i++]) })
          : new Promise((resolve) => signal.addEventListener('abort', () => resolve({ done: true, value: undefined }))),
    }),
  };
  return { ok: true, status: 200, body } as any;
}

describe('connectNotices', () => {
  it('refreshes the live views when notices arrive, and polls slowly while they do', async () => {
    let n = 0;
    const fn = jest.fn(async () => ++n);
    const { result } = renderHook(() => useLive(fn, [], LIVE_INTERVAL));
    await waitFor(() => expect(result.current.value).toBe(1));

    let stop: () => void = () => {};
    act(() => {
      stop = connectNotices(async signal =>
        streamResponse(['event: hello\ndata: {}\n\n', 'event: notices\ndata: [{"source":"hub","kind":"buildruns","type":"ADDED"}]\n\n'], signal),
      );
    });
    // hello refreshes at once (anything missed), the notice a second later at the latest
    await waitFor(() => expect(result.current.value).toBeGreaterThanOrEqual(2));
    await waitFor(() => expect(result.current.value).toBeGreaterThanOrEqual(3), { timeout: 3000 });
    act(() => stop());
  });

  it('gives up without retrying when the backend does not push notices', async () => {
    const open = jest.fn(async () => ({ ok: true, status: 204 }) as any);
    const stop = connectNotices(open);
    await waitFor(() => expect(open).toHaveBeenCalledTimes(1));
    await new Promise(r => setTimeout(r, 50));
    expect(open).toHaveBeenCalledTimes(1);
    stop();
  });
});
