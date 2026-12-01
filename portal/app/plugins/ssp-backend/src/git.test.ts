import { fillLink, GitBackend, GitClient, hostForUrl } from './git';
import { target } from './scaffolder';

const hosts = [
  {
    metadata: { name: 'gitea' },
    spec: { provider: 'gitea', url: 'http://hub-control-plane:30300/ssp', aliases: ['http://gitea-http.gitea.svc.cluster.local:3000/ssp'] },
    status: { links: { repository: 'http://localhost:3000/ssp/{repo}', file: 'http://localhost:3000/ssp/{repo}/src/branch/{ref}/{path}' } },
  },
  { metadata: { name: 'gitea-labs' }, spec: { provider: 'gitea', url: 'http://hub-control-plane:30300/labs' } },
  { metadata: { name: 'github' }, spec: { provider: 'github', url: 'https://github.com/contoso' } },
];
const platform = {
  metadata: { name: 'default' },
  spec: { fleet: { host: 'gitea', name: 'fleet' }, platform: { host: 'gitea', name: 'platform' }, releases: { host: 'gitea', name: 'releases-pr' } },
};
const providers = [{ metadata: { name: 'gitea' }, spec: { service: { name: 'ssp-git-gitea', namespace: 'ssp-module-git-gitea', port: 8080 } } }];

/** A hub with the Git kinds and a provider that keeps files in memory. */
function backend(files: Record<string, string> = {}) {
  const calls: { path: string; body: any }[] = [];
  const b: GitBackend = {
    listCluster: async (plural: string) =>
      plural === 'githosts' ? hosts : plural === 'platformrepositories' ? [platform] : plural === 'gitproviderregistrations' ? providers : [],
    moduleRequest: async (path: string, _method: string, _header: string, body?: any) => {
      calls.push({ path, body });
      const send = (status: number, json: unknown) => ({ status, type: 'application/json', body: JSON.stringify(json) });
      if (path.endsWith('/git/v1/file')) {
        const key = `${body.host}/${body.repo}/${body.path}`;
        return send(200, key in files ? { exists: true, content: files[key] } : { exists: false });
      }
      if (path.endsWith('/git/v1/pull-request')) {
        return send(200, { number: 4, url: `http://localhost:3000/ssp/${body.repo}/pulls/4`, branch: body.branch });
      }
      return send(404, { error: 'no' });
    },
  };
  return { b, calls };
}

describe('hostForUrl', () => {
  it('finds the host by the longest url or alias prefix, or by name', () => {
    expect(hostForUrl(hosts, 'http://gitea-http.gitea.svc.cluster.local:3000/ssp/checkout.git')).toEqual({ host: 'gitea', name: 'checkout', branch: 'main' });
    expect(hostForUrl(hosts, 'http://hub-control-plane:30300/labs/sandbox', 'dev')).toEqual({ host: 'gitea-labs', name: 'sandbox', branch: 'dev' });
    expect(hostForUrl(hosts, 'https://x-token@GitHub.com/contoso/api/')).toEqual({ host: 'github', name: 'api', branch: 'main' });
    expect(hostForUrl(hosts, 'https://github.com/other/api')).toBeUndefined();
    expect(hostForUrl(hosts, 'http://hub-control-plane:30300/ssp/checkout', undefined, 'github')).toBeUndefined();
  });
});

describe('fillLink', () => {
  it('fills a host link template', () => {
    expect(fillLink('http://w/ssp/{repo}/src/branch/{ref}/{path}', 'fleet', 'main', '/np/clusters/a.yaml')).toBe('http://w/ssp/fleet/src/branch/main/np/clusters/a.yaml');
    expect(fillLink(undefined, 'fleet')).toBeUndefined();
  });
});

describe('GitClient', () => {
  it('reads roles, links and the stack folder', async () => {
    const git = new GitClient(backend().b, 'pr', true);
    expect(await git.role('releases')).toEqual({ host: 'gitea', name: 'releases-pr', branch: 'main' });
    expect(git.fleetPath('clusters/x.yaml')).toBe('pr/clusters/x.yaml');
    expect(await git.repoUrl({ host: 'gitea', name: 'fleet', branch: 'main' })).toBe('http://localhost:3000/ssp/fleet');
  });

  it('opens a pull request at the host provider, with only the files that change', async () => {
    const { b, calls } = backend({ 'gitea/fleet/np/clusters/same.yaml': 'same' });
    const git = new GitClient(b, 'np', true);
    const pr = await git.pullRequest({
      repo: await git.role('fleet'), branch: 'cluster/x', title: 't', body: 'b',
      files: [{ path: 'np/clusters/x.yaml', content: 'new' }, { path: 'np/clusters/same.yaml', content: 'same' }, { path: 'np/gone.yaml', delete: true }],
    });
    expect(pr.number).toBe(4);
    const sent = calls.find(c => c.path.endsWith('/pull-request'))!;
    expect(sent.path).toBe('http://ssp-git-gitea.ssp-module-git-gitea.svc:8080/git/v1/pull-request');
    expect(sent.body.files).toEqual([{ path: 'np/clusters/x.yaml', content: 'new' }]);
    await expect(git.pullRequest({ repo: await git.role('fleet'), branch: 'b', title: 't', body: '', files: [{ path: 'np/clusters/same.yaml', content: 'same' }] }))
      .rejects.toThrow('nothing to change');
  });

  it('says which provider a host needs', async () => {
    const git = new GitClient(backend().b, 'np', false);
    await expect(git.fileContent({ host: 'github', name: 'api', branch: 'main' }, 'x')).rejects.toThrow('needs the github provider (module git-github)');
  });
});

describe('the pull request action target', () => {
  const git = new GitClient(backend().b, 'np', true);
  const hub: any = { getApplication: async (n: string) => (n === 'checkout' ? { metadata: { name: n }, spec: { repository: { url: 'http://hub-control-plane:30300/labs/checkout.git' } } } : undefined) };

  it('puts fleet files in the stack folder; the other roles at the root', async () => {
    expect(await target(git, hub, { repository: 'fleet' })).toEqual({ repo: { host: 'gitea', name: 'fleet', branch: 'main' }, folder: 'np/' });
    expect(await target(git, hub, { repository: 'fleet', stack: 'pr' })).toMatchObject({ folder: 'pr/' });
    expect(await target(git, hub, { repository: 'platform' })).toEqual({ repo: { host: 'gitea', name: 'platform', branch: 'main' }, folder: '' });
  });

  it('reads the names from before ADR-015', async () => {
    expect(await target(git, hub, { repo: 'fleet-np' })).toMatchObject({ folder: 'np/' });
    expect(await target(git, hub, { repo: 'fleet-pr' })).toMatchObject({ folder: 'pr/' });
    expect(await target(git, hub, { repo: 'releases-pr' })).toMatchObject({ repo: { name: 'releases-pr' }, folder: '' });
  });

  it('sends application changes to the application\'s own host', async () => {
    expect(await target(git, hub, { application: 'system:default/checkout' })).toEqual({ repo: { host: 'gitea-labs', name: 'checkout', branch: 'main' }, folder: '' });
    await expect(target(git, hub, { repository: 'ledger' })).rejects.toThrow('give a role');
  });
});
