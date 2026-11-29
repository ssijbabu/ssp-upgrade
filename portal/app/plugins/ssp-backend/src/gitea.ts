import { ConflictError } from '@backstage/errors';

/**
 * The Gitea REST calls SSP needs: open pull requests, file contents, and pull requests that add,
 * change or delete files. Used for the local Gitea; GitHub-hosted fleets use Backstage's own actions.
 */
/**
 * `baseUrl` is where the portal calls Gitea (in-cluster); `publicUrl` is where browsers reach it.
 * Gitea builds its links from the host it was called at, so links are moved to `publicUrl`.
 */
export type GiteaOptions = { baseUrl: string; org: string; token: string; publicUrl?: string };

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
 * main, or undefined when it does not exist yet); `delete` removes it.
 */
export type FileChange = {
  path: string;
  content?: string | ((existing: string | undefined) => string);
  delete?: boolean;
};

export class GiteaClient {
  constructor(private readonly o: GiteaOptions) {}

  private async call(method: string, path: string, body?: unknown): Promise<any> {
    const res = await fetch(`${this.o.baseUrl}/api/v1${path}`, {
      method,
      headers: { Authorization: `token ${this.o.token}`, 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (!res.ok) {
      throw new Error(`Gitea ${method} ${path}: ${res.status} ${await res.text()}`);
    }
    return res.status === 204 ? undefined : res.json();
  }

  /** The repository's page, for links. */
  repoUrl(repo: string): string {
    return this.link(`${this.o.baseUrl}/${this.o.org}/${repo}`);
  }

  /** A Gitea URL as browsers reach it. */
  link(url: string): string {
    const from = this.o.baseUrl.replace(/\/+$/, '');
    const to = this.o.publicUrl?.replace(/\/+$/, '');
    if (!to || !url) return url;
    try {
      // Gitea answers with the host the portal called, whatever ROOT_URL says.
      const u = new URL(url);
      const f = new URL(from);
      if (u.host !== f.host) return url;
      return to + u.pathname.replace(new RegExp(`^${f.pathname.replace(/\/+$/, '')}`), '') + u.search + u.hash;
    } catch {
      return url;
    }
  }

  /**
   * What changed lately in the organisation, as a stamp per repository and per pull request: two
   * cheap calls the portal repeats to notice pushes, new pull requests and merges.
   */
  async activity(): Promise<Map<string, string>> {
    const [repos, pulls] = await Promise.all([
      this.call('GET', `/orgs/${this.o.org}/repos?limit=50`),
      this.call('GET', `/repos/issues/search?owner=${this.o.org}&type=pulls&state=all&limit=30`),
    ]);
    const out = new Map<string, string>();
    for (const r of repos ?? []) out.set(`repo/${r.name}`, String(r.updated_at));
    for (const p of pulls ?? []) out.set(`pull/${p.repository?.name}/${p.number}`, `${p.state} ${p.updated_at}`);
    return out;
  }

  /** Open pull requests of a repository, with the files each changes. */
  async openPullRequests(repo: string): Promise<PullRequest[]> {
    const prs: any[] = await this.call('GET', `/repos/${this.o.org}/${repo}/pulls?state=open&limit=50`);
    const out: PullRequest[] = [];
    for (const pr of prs) {
      const files: any[] = await this.call('GET', `/repos/${this.o.org}/${repo}/pulls/${pr.number}/files`);
      out.push({
        number: pr.number,
        title: pr.title,
        url: this.link(pr.html_url),
        user: pr.user?.login ?? '',
        files: files.map(f => f.filename),
        createdAt: pr.created_at,
      });
    }
    return out;
  }

  /** A file's content on a branch, or undefined when it does not exist. */
  async fileContent(repo: string, path: string, ref = 'main'): Promise<string | undefined> {
    return (await this.file(repo, path, ref))?.content;
  }

  private async file(repo: string, path: string, ref = 'main'): Promise<{ content: string; sha: string } | undefined> {
    try {
      const f = await this.call('GET', `/repos/${this.o.org}/${repo}/contents/${path}?ref=${ref}`);
      return { content: Buffer.from(f.content, 'base64').toString('utf8'), sha: f.sha };
    } catch {
      return undefined;
    }
  }

  private async branchExists(repo: string, branch: string): Promise<boolean> {
    try {
      await this.call('GET', `/repos/${this.o.org}/${repo}/branches/${encodeURIComponent(branch)}`);
      return true;
    } catch {
      return false;
    }
  }

  /** Creates a branch with one file (added or replaced) and opens a pull request to main. */
  async pullRequestWithFile(opts: {
    repo: string; branch: string; path: string; content: string; title: string; body: string;
  }): Promise<{ number: number; url: string }> {
    return this.pullRequest({ ...opts, files: [{ path: opts.path, content: opts.content }] });
  }

  /**
   * Creates a branch from main with all the file changes in one commit and opens a pull request.
   * When the branch exists already (an earlier request), a numbered branch is used.
   */
  async pullRequest(opts: {
    repo: string; branch: string; files: FileChange[]; title: string; body: string;
  }): Promise<{ number: number; url: string; branch: string }> {
    const base = `/repos/${this.o.org}/${opts.repo}`;
    let branch = opts.branch;
    for (let i = 2; await this.branchExists(opts.repo, branch); i++) {
      branch = `${opts.branch}-${i}`;
    }
    const files = [];
    for (const f of opts.files) {
      const current = await this.file(opts.repo, f.path);
      if (f.delete) {
        if (current) {
          files.push({ operation: 'delete', path: f.path, sha: current.sha });
        }
        continue;
      }
      const content = typeof f.content === 'function' ? f.content(current?.content) : f.content ?? '';
      if (current && current.content === content) {
        continue;
      }
      files.push({
        operation: current ? 'update' : 'create',
        path: f.path,
        content: Buffer.from(content, 'utf8').toString('base64'),
        ...(current ? { sha: current.sha } : {}),
      });
    }
    if (files.length === 0) {
      throw new ConflictError('nothing to change: the repository already has these files');
    }
    await this.call('POST', `${base}/contents`, { branch: 'main', new_branch: branch, message: opts.title, files });
    const pr = await this.call('POST', `${base}/pulls`, { base: 'main', head: branch, title: opts.title, body: opts.body });
    return { number: pr.number, url: this.link(pr.html_url), branch };
  }
}
