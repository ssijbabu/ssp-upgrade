import type { PullRequest } from './gitea';

/** Where a cluster or application request is, from pull request to Ready (plan week 4, day 18). */
export type RequestStatus = {
  kind: 'cluster' | 'application';
  name: string;
  /** PullRequestOpen, then the hub's phase (Provisioning, Registering, Ready...) or Onboarding/Ready. */
  stage: string;
  message?: string;
  pullRequest?: { number: number; url: string; user: string; title: string };
};

const FOLDERS: Record<string, RequestStatus['kind']> = { 'clusters/': 'cluster', 'applications/': 'application' };

/** Pure: combines open pull requests with what the hub reports. */
export function requestStatus(prs: PullRequest[], clusters: any[], applications: any[]): RequestStatus[] {
  const out: RequestStatus[] = [];
  const seen = new Set<string>();
  for (const pr of prs) {
    for (const file of pr.files) {
      const folder = Object.keys(FOLDERS).find(f => file.startsWith(f) && file.endsWith('.yaml'));
      if (!folder) continue;
      const kind = FOLDERS[folder];
      const name = file.substring(folder.length, file.length - '.yaml'.length);
      seen.add(`${kind}/${name}`);
      out.push({
        kind, name, stage: 'PullRequestOpen', message: 'waiting for a platform engineer to review and merge',
        pullRequest: { number: pr.number, url: pr.url, user: pr.user, title: pr.title },
      });
    }
  }
  for (const c of clusters) {
    if (seen.has(`cluster/${c.metadata.name}`)) continue;
    out.push({ kind: 'cluster', name: c.metadata.name, stage: c.status?.phase ?? 'Pending', message: c.status?.message });
  }
  for (const a of applications) {
    if (seen.has(`application/${a.metadata.name}`)) continue;
    const ready = (a.status?.conditions ?? []).find((x: any) => x.type === 'Ready');
    const deleting = a.metadata.deletionTimestamp ? 'Deleting' : undefined;
    out.push({
      kind: 'application', name: a.metadata.name,
      stage: deleting ?? (ready?.status === 'True' ? 'Ready' : 'Onboarding'),
      message: ready?.message,
    });
  }
  return out.sort((x, y) => (x.kind + x.name).localeCompare(y.kind + y.name));
}
