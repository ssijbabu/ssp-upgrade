import { ConflictError } from '@backstage/errors';
import { directUrl, proxyPath } from './modules';

/**
 * The portal's side of the Git host contract (ADR-015): finds which Git host a repository is on
 * (GitHost objects; SSP's own repositories by role from PlatformRepositories) and calls that host's
 * provider module. The portal never talks to a Git host's API itself and holds no Git credential.
 */

/** A repository on a host. */
export type RepoRef = { host: string; name: string; branch: string };

export type PullRequest = {
  number: number;
  title: string;
  url: string;
  user: string;
  files: string[];
  createdAt: string;
};

/**
 * One file of a pull request: `content` replaces the file (a function gets the current content on
 * the branch, or undefined when it does not exist yet); `delete` removes it.
 */
export type FileChange = {
  path: string;
  content?: string | ((existing: string | undefined) => string);
  delete?: boolean;
};

export type Role = 'fleet' | 'platform' | 'releases';

/** What the router reads from the hub, and how it reaches a provider. */
export type GitBackend = {
  listCluster(plural: string): Promise<any[]>;
  moduleRequest(path: string, method: string, userHeader: string, body?: unknown): Promise<{ status: number; type: string; body: string }>;
};

/** Lower-case scheme and host, no credentials, no trailing slash or .git (as GitHosts.java). */
export function normalise(url: string): string {
  let u = url.trim().replace(/^(https?:\/\/)[^@/]+@/, '$1');
  const scheme = u.indexOf('://');
  if (scheme > 0) {
    const slash = u.indexOf('/', scheme + 3);
    const head = slash < 0 ? u : u.substring(0, slash);
    u = head.toLowerCase() + (slash < 0 ? '' : u.substring(slash));
  }
  u = u.replace(/\/+$/, '');
  return u.endsWith('.git') ? u.slice(0, -4) : u;
}

/** The host of a repository URL: the named one, else the longest url or alias prefix. Pure. */
export function hostForUrl(hosts: any[], url: string, branch?: string, explicitHost?: string): RepoRef | undefined {
  const u = normalise(url);
  let best: RepoRef | undefined;
  let bestLength = -1;
  for (const h of hosts) {
    if (explicitHost && h.metadata?.name !== explicitHost) continue;
    for (const base of [h.spec?.url, ...(h.spec?.aliases ?? [])].filter(Boolean)) {
      const b = normalise(base);
      if (u.startsWith(`${b}/`) && b.length > bestLength && u.length > b.length + 1) {
        bestLength = b.length;
        best = { host: h.metadata.name, name: u.substring(b.length + 1), branch: branch ?? 'main' };
      }
    }
  }
  return best;
}

/** Fills a GitHost link template ({repo}, {ref}, {path}, {number}). */
export function fillLink(template: string | undefined, repo: string, ref = 'main', path = '', number?: number): string | undefined {
  if (!template) return undefined;
  return template
    .replace('{repo}', repo)
    .replace('{ref}', ref)
    .replace('{path}', path.replace(/^\//, ''))
    .replace('{number}', number === undefined ? '' : String(number));
}

export class GitClient {
  private cache?: { at: number; hosts: any[]; platform?: any; providers: any[] };

  /**
   * `stack` is this hub's (np, pr): its folder in the fleet repository. `direct`: call providers at
   * their services (in the hub) instead of through the API server's service proxy.
   */
  constructor(private readonly hub: GitBackend, readonly stack: string, private readonly direct: boolean) {}

  private async state() {
    if (this.cache && Date.now() - this.cache.at < 10_000) return this.cache;
    const [hosts, platforms, providers] = await Promise.all([
      this.hub.listCluster('githosts'),
      this.hub.listCluster('platformrepositories'),
      this.hub.listCluster('gitproviderregistrations'),
    ]);
    this.cache = { at: Date.now(), hosts, platform: platforms.find(p => p.metadata?.name === 'default'), providers };
    return this.cache;
  }

  /** Whether the stack has any Git host (otherwise the portal cannot propose changes). */
  async configured(): Promise<boolean> {
    return (await this.state()).hosts.length > 0;
  }

  async hosts(): Promise<any[]> {
    return (await this.state()).hosts;
  }

  /** A repository of a role. */
  async role(role: Role): Promise<RepoRef> {
    const r = (await this.state()).platform?.spec?.[role];
    if (!r?.host || !r?.name) {
      throw new Error(`PlatformRepositories "default" names no ${role} repository`);
    }
    return { host: r.host, name: r.name, branch: r.branch ?? 'main' };
  }

  /** The folder of this stack in the fleet repository, for example "np/". */
  fleetPath(path: string): string {
    return `${this.stack}/${path.replace(/^\//, '')}`;
  }

  /** An application's repository on its host. */
  async application(app: any): Promise<RepoRef> {
    const r = app?.spec?.repository;
    if (!r?.url) {
      throw new Error(`application ${app?.metadata?.name} has no repository`);
    }
    const ref = hostForUrl((await this.state()).hosts, r.url, r.branch, r.host);
    if (!ref) {
      throw new Error(`no Git host for ${r.url}: a platform engineer adds a GitHost, or the application's repository URL is wrong`);
    }
    return ref;
  }

  /** Web links of a host, from its status. */
  async links(host: string): Promise<{ repository?: string; file?: string; pullRequest?: string }> {
    const h = (await this.state()).hosts.find(x => x.metadata?.name === host);
    return h?.status?.links ?? {};
  }

  async repoUrl(repo: RepoRef): Promise<string | undefined> {
    return fillLink((await this.links(repo.host)).repository, repo.name);
  }

  async fileUrl(repo: RepoRef, path: string): Promise<string | undefined> {
    return fillLink((await this.links(repo.host)).file, repo.name, repo.branch, path);
  }

  /** A file's content, or undefined when it does not exist. */
  async fileContent(repo: RepoRef, path: string): Promise<string | undefined> {
    const f = await this.call(repo.host, '/file', { host: repo.host, repo: repo.name, path, ref: repo.branch });
    return f.exists ? f.content : undefined;
  }

  /**
   * A pull request from a new branch with all the file changes in one commit. Changes that leave a
   * file as it is are dropped; when none is left, a ConflictError.
   */
  async pullRequest(opts: { repo: RepoRef; branch: string; files: FileChange[]; title: string; body: string }): Promise<{ number: number; url: string; branch: string }> {
    const files: { path: string; content?: string; delete?: boolean }[] = [];
    for (const f of opts.files) {
      const current = await this.fileContent(opts.repo, f.path);
      if (f.delete) {
        if (current !== undefined) files.push({ path: f.path, delete: true });
        continue;
      }
      const content = typeof f.content === 'function' ? f.content(current) : f.content ?? '';
      if (current !== undefined && current === content) continue;
      files.push({ path: f.path, content });
    }
    if (files.length === 0) {
      throw new ConflictError('nothing to change: the repository already has these files');
    }
    return this.call(opts.repo.host, '/pull-request', {
      host: opts.repo.host, repo: opts.repo.name, base: opts.repo.branch, branch: opts.branch,
      title: opts.title, body: opts.body, files,
    });
  }

  async openPullRequests(repo: RepoRef): Promise<PullRequest[]> {
    return (await this.call(repo.host, '/pull-requests', { host: repo.host, repo: repo.name, state: 'open' })).items ?? [];
  }

  /** Stamps per repository and pull request of one host, to notice changes. */
  async activity(host: string, repos: string[] = []): Promise<Map<string, string>> {
    const out = await this.call(host, '/activity', { host, repos });
    return new Map(Object.entries(out.stamps ?? {}).map(([k, v]) => [k, String(v)]));
  }

  /**
   * Stamps of every host the stack uses, merged (repo/<name>, pull/<name>/<number>). A host that
   * cannot be read is skipped this time; a name on two hosts gets both stamps.
   */
  async allActivity(): Promise<Map<string, string>> {
    const out = new Map<string, string>();
    for (const h of await this.hosts()) {
      try {
        for (const [k, v] of await this.activity(h.metadata.name)) {
          out.set(k, out.has(k) ? `${out.get(k)}|${v}` : v);
        }
      } catch {
        // Unreachable host: its pages poll; the next check tries again.
      }
    }
    return out;
  }

  private async call(host: string, path: string, body: unknown): Promise<any> {
    const s = await this.state();
    const h = s.hosts.find(x => x.metadata?.name === host);
    if (!h) throw new Error(`no GitHost ${host}`);
    const reg = s.providers.find(p => p.metadata?.name === h.spec?.provider);
    const svc = reg?.spec?.service;
    if (!svc) {
      throw new Error(`Git host ${host} needs the ${h.spec?.provider} provider (module git-${h.spec?.provider}), which is not enabled`);
    }
    const api = { service: svc.name, namespace: svc.namespace, port: svc.port ?? 8080, basePath: '/git/v1' };
    const target = this.direct ? directUrl(api as any, path, '') : proxyPath(api as any, path, '');
    const out = await this.hub.moduleRequest(target, 'POST', '', body);
    let parsed: any;
    try {
      parsed = JSON.parse(out.body);
    } catch {
      parsed = { error: out.body };
    }
    if (out.status === 409) throw new ConflictError(parsed?.error ?? 'nothing to change');
    if (out.status >= 300) throw new Error(`Git host ${host}: ${parsed?.error ?? out.status}`);
    return parsed;
  }
}
