import { EventEmitter } from 'node:events';
import { GitWatcher, gitNotices, noticeOf, NoticeBus, streamNotices } from './events';

const logger: any = { debug: jest.fn(), warn: jest.fn(), info: jest.fn(), error: jest.fn() };

describe('noticeOf', () => {
  it('names the object and its application', () => {
    expect(noticeOf('hub', 'releasebindings', 'MODIFIED', { metadata: { namespace: 'app-checkout', name: 'checkout-api-dv', spec: 'ignored' } })).toEqual({
      source: 'hub', kind: 'releasebindings', type: 'MODIFIED', namespace: 'app-checkout', name: 'checkout-api-dv', application: 'checkout',
    });
    expect(noticeOf('hub', 'applications', 'ADDED', { metadata: { name: 'checkout' } }).application).toBe('checkout');
    expect(noticeOf('hub', 'environments', 'MODIFIED', { metadata: { name: 'dv' } }).application).toBeUndefined();
  });
});

describe('gitNotices', () => {
  it('reports new and changed stamps, not unchanged ones', () => {
    const before = new Map([['repo/checkout', 't1'], ['pull/checkout/8', 'open t1']]);
    const after = new Map([['repo/checkout', 't1'], ['pull/checkout/8', 'closed t2'], ['pull/releases-pr/9', 'open t2']]);
    expect(gitNotices(before, after)).toEqual([
      { source: 'git', kind: 'pull', type: 'CHANGED', name: 'checkout#8', application: 'checkout' },
      { source: 'git', kind: 'pull', type: 'ADDED', name: 'releases-pr#9', application: 'releases-pr' },
    ]);
  });
});

describe('NoticeBus', () => {
  it('sends one batch per window with one notice per object', () => {
    const bus = new NoticeBus(1000);
    const got: any[] = [];
    bus.subscribe(b => got.push(b));
    bus.publish({ source: 'hub', kind: 'releasebindings', type: 'ADDED', namespace: 'app-a', name: 'x' });
    bus.publish({ source: 'hub', kind: 'releasebindings', type: 'MODIFIED', namespace: 'app-a', name: 'x' });
    bus.publish({ source: 'hub', kind: 'buildruns', type: 'ADDED', namespace: 'app-a', name: 'y' });
    expect(got).toEqual([]);
    bus.flush();
    expect(got).toHaveLength(1);
    expect(got[0].map((n: any) => `${n.kind}/${n.name}/${n.type}`)).toEqual(['releasebindings/x/MODIFIED', 'buildruns/y/ADDED']);
  });
});

describe('GitWatcher', () => {
  it('only checks the Git hosts while someone listens, and reports what changed since the last check', async () => {
    const bus = new NoticeBus(1000);
    let stamps = new Map([['repo/checkout', 't1']]);
    const git = { allActivity: jest.fn(async () => stamps) };
    const w = new GitWatcher(git, bus, logger);
    await w.check();
    expect(git.allActivity).not.toHaveBeenCalled();

    const got: any[] = [];
    bus.subscribe(b => got.push(...b));
    await w.check(); // the starting point: nothing to report
    stamps = new Map([['repo/checkout', 't2']]);
    await w.check();
    bus.flush();
    expect(got.map(n => n.name)).toEqual(['checkout']);
  });
});

describe('streamNotices', () => {
  it('writes notices as server-sent events and stops when the page goes away', () => {
    const bus = new NoticeBus(1000);
    const req = new EventEmitter() as any;
    const chunks: string[] = [];
    const headers: Record<string, string> = {};
    const res: any = {
      status: jest.fn(() => res),
      setHeader: (k: string, v: string) => (headers[k] = v),
      flushHeaders: jest.fn(),
      write: (c: string) => chunks.push(c),
    };
    streamNotices(bus, req, res);
    expect(headers['Content-Type']).toBe('text/event-stream');
    expect(headers['Cache-Control']).toContain('no-transform');
    bus.publish({ source: 'hub', kind: 'buildruns', type: 'ADDED', namespace: 'app-a', name: 'b1' });
    bus.flush();
    expect(chunks.join('')).toContain('event: notices\ndata: [{"source":"hub","kind":"buildruns"');
    req.emit('close');
    expect(bus.subscribers).toBe(0);
  });
});
