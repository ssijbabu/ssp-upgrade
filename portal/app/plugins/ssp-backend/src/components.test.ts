import { componentsWithReleases } from './components';

describe('componentsWithReleases', () => {
  it('gives components without a Component object (the production hub) a view', () => {
    const release = { metadata: { name: 'api-1', creationTimestamp: '2026-01-01T00:00:00Z' }, spec: { component: 'api' } };
    const binding = { metadata: { name: 'api-pr' }, spec: { component: 'api', environment: 'pr' }, status: { release: 'api-1' } };
    const out = componentsWithReleases([], [release], [binding]);
    expect(out.map(c => c.component.metadata.name)).toEqual(['api']);
    expect(out[0].component.exported).toBe(true);
    expect(out[0].releases.map(r => r.name)).toEqual(['api-1']);
    expect(out[0].bindings.map(b => b.environment)).toEqual(['pr']);
    // A component that has its object is not listed twice.
    const both = componentsWithReleases([{ metadata: { name: 'api' }, status: {} }], [release], [binding]);
    expect(both).toHaveLength(1);
    expect(both[0].component.exported).toBeUndefined();
  });

  it('groups releases (newest first) and bindings under their component', () => {
    const out = componentsWithReleases(
      [{ metadata: { name: 'api' }, status: { latestRelease: 'api-2' } }],
      [
        { metadata: { name: 'api-1', creationTimestamp: '2026-01-01T00:00:00Z' }, spec: { component: 'api', workload: { container: { image: 'i:1' } } } },
        { metadata: { name: 'api-2', creationTimestamp: '2026-01-02T00:00:00Z' }, spec: { component: 'api', sourceCommit: 'abc' } },
        { metadata: { name: 'web-1', creationTimestamp: '2026-01-02T00:00:00Z' }, spec: { component: 'web' } },
      ],
      [
        { metadata: { name: 'api-dv' }, spec: { component: 'api', environment: 'dv' }, status: { release: 'api-2', conditions: [{ type: 'Ready', status: 'True' }] } },
        { metadata: { name: 'api-te' }, spec: { release: 'api-1', environment: 'te' } },
        { metadata: { name: 'web-dv' }, spec: { component: 'web', environment: 'dv' } },
      ],
    );
    expect(out[0].releases.map(r => `${r.name}${r.latest ? '*' : ''}`)).toEqual(['api-2*', 'api-1']);
    expect(out[0].releases[0].sourceCommit).toBe('abc');
    expect(out[0].bindings.map(b => `${b.name} ${b.release} ${b.follows}`)).toEqual(['api-dv api-2 true', 'api-te api-1 false']);
  });
});
