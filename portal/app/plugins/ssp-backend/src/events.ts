/**
 * Change notices for the portal: the backend watches what its pages show (the hubs' SSP objects,
 * add-ons, Flux sources and incident events, and the Git hosts) and pushes a small notice to every open
 * page, which then reloads what it shows. Notices say what changed, never the object itself: the
 * page reads it again through the usual routes and their access checks.
 */
import https from 'node:https';
import express from 'express';
import { KubeConfig, Watch } from '@kubernetes/client-node';
import { LoggerService } from '@backstage/backend-plugin-api';

export type Notice = {
  /** hub (non-production), production, or git. */
  source: 'hub' | 'production' | 'git';
  /** The resource (plural), or for Git: repo or pull. */
  kind: string;
  /** ADDED, MODIFIED, DELETED, or CHANGED for Git. */
  type: string;
  namespace?: string;
  name?: string;
  /** The application it belongs to, when it does (namespace app-<name>, or the repository). */
  application?: string;
  /** The module whose resource changed (from its NoticeSource), so its views can refresh alone. */
  module?: string;
};

/** A watched collection: the API path of the list, and an optional field selector. */
export type WatchSpec = { kind: string; path: string; fieldSelector?: string; module?: string };

const SSP = '/apis/ssp.io/v1beta2';

/** What core's pages show; modules add theirs with NoticeSource objects (ADR-013 contract 8). */
export const HUB_WATCHES: WatchSpec[] = [
  ...['applications', 'components', 'componentreleases', 'releasebindings', 'workloads', 'environments',
    'promotionpaths', 'applicationtypes', 'clustercomponenttypes', 'clustertraits']
    .map(kind => ({ kind, path: `${SSP}/${kind}` })),
  { kind: 'gitrepositories', path: '/apis/source.toolkit.fluxcd.io/v1/gitrepositories' },
  // Enabling, upgrading or removing a module changes what the portal shows (discovery).
  { kind: 'modules', path: '/apis/ssp.io/v1alpha1/modules' },
];

/** What the production hub's pages show (read by the production-stack module's view too). */
export const PRODUCTION_WATCHES: WatchSpec[] = [
  ...['releasebindings', 'environments'].map(kind => ({ kind, path: `${SSP}/${kind}` })),
];

/** The watches a NoticeSource asks for. */
export function noticeSourceWatches(sources: any[]): WatchSpec[] {
  const out: WatchSpec[] = [];
  for (const ns of sources) {
    for (const r of ns.spec?.resources ?? []) {
      const base = r.group ? `/apis/${r.group}/${r.version ?? 'v1'}` : `/api/${r.version ?? 'v1'}`;
      out.push({ kind: r.resource, path: `${base}/${r.resource}`, fieldSelector: r.fieldSelector, module: ns.spec?.module });
    }
  }
  return out;
}

/** A watch event as a notice. */
export function noticeOf(source: Notice['source'], kind: string, type: string, obj: any): Notice {
  const namespace: string | undefined = obj?.metadata?.namespace || undefined;
  const name: string | undefined = obj?.metadata?.name || undefined;
  const application = namespace?.startsWith('app-')
    ? namespace.substring(4)
    : kind === 'applications' ? name : undefined;
  return { source, kind, type, namespace, name, application };
}

/** What differs between two Git activity stamps (every Git host, ADR-015), as notices. */
export function gitNotices(before: Map<string, string>, after: Map<string, string>): Notice[] {
  const out: Notice[] = [];
  for (const [key, stamp] of after) {
    if (before.get(key) === stamp) continue;
    const [kind, repo, number] = key.split('/');
    out.push({ source: 'git', kind, type: before.has(key) ? 'CHANGED' : 'ADDED', name: number ? `${repo}#${number}` : repo, application: repo });
  }
  return out;
}

type Listener = (batch: Notice[]) => void;

/**
 * Fans notices out to the open streams, a batch at a time: a merge touches many objects at once,
 * and a page should reload once for all of them.
 */
export class NoticeBus {
  private readonly listeners = new Set<Listener>();
  private pending: Notice[] = [];
  private timer?: ReturnType<typeof setTimeout>;

  constructor(private readonly batchMs = 250) {}

  publish(n: Notice) {
    this.pending.push(n);
    if (!this.timer) {
      this.timer = setTimeout(() => this.flush(), this.batchMs);
    }
  }

  flush() {
    if (this.timer) clearTimeout(this.timer);
    this.timer = undefined;
    const batch = this.pending;
    this.pending = [];
    if (!batch.length) return;
    // One notice per object: the type of its last change.
    const seen = new Map<string, Notice>();
    for (const n of batch) seen.set(`${n.source}/${n.kind}/${n.namespace ?? ''}/${n.name ?? ''}`, n);
    const unique = [...seen.values()];
    for (const l of this.listeners) l(unique);
  }

  subscribe(l: Listener): () => void {
    this.listeners.add(l);
    return () => this.listeners.delete(l);
  }

  get subscribers() {
    return this.listeners.size;
  }
}

/** GET a JSON document from the API server with the kubeconfig's credentials. */
async function getJson(kc: KubeConfig, path: string): Promise<any> {
  const cluster = kc.getCurrentCluster();
  if (!cluster) throw new Error('no cluster in the kubeconfig');
  const url = new URL(cluster.server.replace(/\/$/, '') + path);
  const options: https.RequestOptions = { method: 'GET', headers: { Accept: 'application/json' } };
  await kc.applyToHTTPSOptions(options);
  return new Promise((resolve, reject) => {
    const req = https.request(url, options, res => {
      let body = '';
      res.on('data', d => (body += d));
      res.on('end', () => {
        if ((res.statusCode ?? 500) >= 300) {
          const err: any = new Error(`GET ${path}: ${res.statusCode} ${body.substring(0, 200)}`);
          err.code = res.statusCode;
          reject(err);
          return;
        }
        try {
          resolve(JSON.parse(body));
        } catch {
          reject(new Error(`GET ${path}: not JSON`));
        }
      });
    });
    req.on('error', reject);
    req.end();
  });
}

/**
 * Keeps a watch open on each collection: list once for a starting point, then watch from it and
 * resume from the last version seen when the API server closes the watch (it does every few
 * minutes). Only changes after the start are published, not what already exists.
 */
export class KubeWatcher {
  private stopped = false;
  private readonly aborts = new Set<AbortController>();

  constructor(
    private readonly kc: KubeConfig,
    private readonly source: Notice['source'],
    private readonly specs: WatchSpec[],
    private readonly bus: NoticeBus,
    private readonly logger: LoggerService,
  ) {}

  private readonly started = new Set<string>();

  start() {
    for (const spec of this.specs) this.add(spec);
  }

  /** Starts watching one more collection (a module's NoticeSource), once. */
  add(spec: WatchSpec) {
    const key = `${spec.path}?${spec.fieldSelector ?? ''}`;
    if (this.started.has(key) || this.stopped) return;
    this.started.add(key);
    void this.run(spec);
  }

  stop() {
    this.stopped = true;
    for (const a of this.aborts) a.abort();
  }

  private async run(spec: WatchSpec) {
    const watch = new Watch(this.kc);
    // The client closes a watch that is quiet for 30s by default (a private setting); the API server ends it after
    // timeoutSeconds anyway, and bookmarks arrive in between.
    (watch as any).requestTimeoutMs = 330_000;
    const selector = spec.fieldSelector ? `&fieldSelector=${encodeURIComponent(spec.fieldSelector)}` : '';
    let version: string | undefined;
    let failures = 0;
    while (!this.stopped) {
      try {
        if (!version) {
          const list = await getJson(this.kc, `${spec.path}?limit=1${selector}`);
          version = String(list?.metadata?.resourceVersion ?? '');
        }
        await new Promise<void>((resolve, reject) => {
          let abort: AbortController | undefined;
          watch
            .watch(
              spec.path,
              { resourceVersion: version, allowWatchBookmarks: true, timeoutSeconds: 300, fieldSelector: spec.fieldSelector },
              (type, obj) => {
                if (type === 'ERROR') {
                  // 410 Gone: the starting version is too old; start over from a new list.
                  if (obj?.code === 410) version = undefined;
                  return;
                }
                const v = obj?.metadata?.resourceVersion;
                if (v) version = v;
                if (type === 'BOOKMARK') return;
                failures = 0;
                this.bus.publish({ ...noticeOf(this.source, spec.kind, type, obj), module: spec.module });
              },
              err => {
                if (abort) this.aborts.delete(abort);
                if (err && !this.stopped && err?.name !== 'AbortError' && err?.name !== 'TimeoutError') reject(err);
                else resolve();
              },
            )
            .then(a => {
              abort = a;
              this.aborts.add(a);
              if (this.stopped) a.abort();
            }, reject);
        });
      } catch (e: any) {
        if (this.stopped) return;
        if (e?.code === 404 || e?.statusCode === 404) {
          // The kind is not installed on this hub: nothing to watch.
          this.logger.debug(`ssp events: ${this.source} ${spec.kind} is not served; not watching it`);
          return;
        }
        failures++;
        version = failures > 2 ? undefined : version;
        const wait = Math.min(30_000, 1000 * 2 ** Math.min(failures, 5));
        if (failures === 1 || failures % 10 === 0) {
          this.logger.warn(`ssp events: watch of ${this.source} ${spec.kind} failed (${e?.message ?? e}); retrying in ${wait / 1000}s`);
        }
        await new Promise(r => setTimeout(r, wait));
      }
    }
  }
}

/**
 * Notices from the Git hosts (ADR-015). The backend asks each host's provider for its recent
 * activity, once for every open page, instead of relying on webhooks reaching it.
 */
export class GitWatcher {
  private timer?: ReturnType<typeof setInterval>;
  private last?: Map<string, string>;
  private busy = false;

  constructor(
    private readonly git: { allActivity(): Promise<Map<string, string>> },
    private readonly bus: NoticeBus,
    private readonly logger: LoggerService,
    private readonly intervalMs = 5000,
  ) {}

  start() {
    void this.check();
    this.timer = setInterval(() => void this.check(), this.intervalMs);
  }

  stop() {
    if (this.timer) clearInterval(this.timer);
  }

  async check() {
    // Nobody is looking: skip the calls, and start over from what is there when someone is.
    if (this.busy) return;
    if (this.bus.subscribers === 0) {
      this.last = undefined;
      return;
    }
    this.busy = true;
    try {
      const now = await this.git.allActivity();
      if (this.last) for (const n of gitNotices(this.last, now)) this.bus.publish(n);
      this.last = now;
    } catch (e: any) {
      this.logger.debug(`ssp events: Git activity check failed: ${e?.message ?? e}`);
    } finally {
      this.busy = false;
    }
  }
}

/**
 * The event stream (Server-Sent Events): a `notices` event per batch, and a comment every 20
 * seconds so proxies keep the connection open. `no-transform` keeps the compression middleware
 * from buffering it.
 */
export function streamNotices(bus: NoticeBus, req: express.Request, res: express.Response, heartbeatMs = 20_000) {
  res.status(200);
  res.setHeader('Content-Type', 'text/event-stream');
  res.setHeader('Cache-Control', 'no-cache, no-transform');
  res.setHeader('Connection', 'keep-alive');
  res.setHeader('X-Accel-Buffering', 'no');
  res.flushHeaders?.();
  const send = (chunk: string) => {
    res.write(chunk);
    (res as any).flush?.();
  };
  send('retry: 3000\nevent: hello\ndata: {}\n\n');
  const off = bus.subscribe(batch => send(`event: notices\ndata: ${JSON.stringify(batch)}\n\n`));
  const beat = setInterval(() => send(': ping\n\n'), heartbeatMs);
  req.on('close', () => {
    clearInterval(beat);
    off();
  });
}
