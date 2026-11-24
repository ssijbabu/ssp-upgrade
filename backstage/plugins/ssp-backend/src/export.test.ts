import { parse } from 'yaml';
import { exportFiles, exportedBinding } from './export';

const release = {
  metadata: { name: 'api-abc', namespace: 'app-shop', labels: { 'ssp.io/component': 'api' } },
  spec: { component: 'api', sourceCommit: 'c0ffee', build: { template: 'dockerfile', path: 'svc' }, workload: { container: { image: 'r/api@sha256:1' } } },
};
const ready = { type: 'Ready', status: 'True', message: 'ready on 1 cluster' };

describe('exportFiles', () => {
  it('writes release, binding and evidence like kubectl ssp release export', () => {
    const out = exportFiles({
      application: 'shop', release, repositoryUrl: 'http://git/ssp/shop.git', from: 'te', to: 'pr',
      bindings: [{ spec: { environment: 'te' }, status: { release: 'api-abc', conditions: [ready], clusters: [{ name: 'c1', state: 'Available' }] } }],
      builds: [{ metadata: { name: 'b1' }, spec: { revision: 'c0ffee' }, status: { phase: 'Succeeded', cluster: 'np-build' } }],
    });
    expect(out.error).toBeUndefined();
    expect(out.files!.map(f => f.path)).toEqual(['apps/shop/releases/api-abc.yaml', 'apps/shop/bindings/api-pr.yaml', 'apps/shop/evidence/api-abc.md']);
    const r = parse((out.files![0].content as (e?: string) => string)(undefined));
    expect(r.metadata.annotations['ssp.io/export-schema']).toBe('1');
    expect(r.metadata.annotations['ssp.io/exported-image']).toBe('r/api@sha256:1');
    expect(r.spec.build.repository).toBe('http://git/ssp/shop.git');
    expect(release.spec.build).not.toHaveProperty('repository');
    expect(out.evidence).toContain('| c1 | Available |');
    expect(out.evidence).toContain('b1 on np-build');
  });

  it('refuses a release that is not Ready where it runs', () => {
    const out = exportFiles({ application: 'shop', release, repositoryUrl: 'u', from: 'te', to: 'pr', bindings: [], builds: [] });
    expect(out.error).toContain('not running Ready in te');
  });

  it('refuses a release production cannot rebuild', () => {
    const out = exportFiles({ application: 'shop', release: { ...release, spec: { component: 'api' } }, from: 'te', to: 'pr', bindings: [], builds: [] });
    expect(out.error).toContain('cannot rebuild');
  });

  it('changes only the release of an existing production binding', () => {
    const existing = 'spec:\n  component: api\n  environment: pr\n  release: api-old\n  overrides: {}\n';
    expect(exportedBinding(existing, 'app-shop', 'api', 'pr', 'api-new')).toBe(existing.replace('api-old', 'api-new'));
  });
});

describe('export keeps what is there', () => {
  it('keeps the final newline of the binding and an existing release file', () => {
    expect(exportedBinding('spec:\n  release: a\n', 'ns', 'api', 'pr', 'b')).toBe('spec:\n  release: b\n');
    const out = exportFiles({
      application: 'shop', release, repositoryUrl: 'u', from: 'te', to: 'pr',
      bindings: [{ spec: { environment: 'te' }, status: { release: 'api-abc', conditions: [ready] } }], builds: [],
    });
    expect((out.files![0].content as (e?: string) => string)('as exported before')).toBe('as exported before');
  });
});
