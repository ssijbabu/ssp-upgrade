import { GiteaClient } from './gitea';

describe('GiteaClient.link', () => {
  const client = (publicUrl?: string) =>
    new GiteaClient({ baseUrl: 'http://gitea-http.gitea.svc.cluster.local:3000', org: 'ssp', token: 't', publicUrl });

  it('moves links Gitea built from the in-cluster host to the public URL', () => {
    expect(client('http://localhost:3000/').link('http://gitea-http.gitea.svc.cluster.local:3000/ssp/fleet-np/pulls/1'))
      .toBe('http://localhost:3000/ssp/fleet-np/pulls/1');
  });

  it('uses the public URL for repository pages', () => {
    expect(client('http://localhost:3000').repoUrl('fleet-np')).toBe('http://localhost:3000/ssp/fleet-np');
  });

  it('leaves links alone without a public URL, or on another host', () => {
    expect(client().link('http://gitea-http.gitea.svc.cluster.local:3000/ssp/x')).toBe('http://gitea-http.gitea.svc.cluster.local:3000/ssp/x');
    expect(client('http://localhost:3000').link('http://localhost:3000/ssp/x')).toBe('http://localhost:3000/ssp/x');
  });
});
