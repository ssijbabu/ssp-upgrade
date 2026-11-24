import { clean, platformKind, withResource } from './platform';
import { applicationName, changes } from './scaffolder';

describe('withResource', () => {
  const k = 'apiVersion: kustomize.config.k8s.io/v1beta1\nkind: Kustomization\nresources:\n  - web-service.yaml\n';
  it('adds a file once', () => {
    const out = withResource(k, 'worker.yaml');
    expect(out).toContain('  - web-service.yaml\n  - worker.yaml\n');
    expect(withResource(out, 'worker.yaml')).toBe(out);
  });
  it('creates the kustomization', () => {
    expect(withResource(undefined, 'a.yaml')).toContain('resources:\n  - a.yaml');
  });
});

describe('platform kinds', () => {
  it('knows where each lives', () => {
    expect(platformKind('traits')?.plural).toBe('clustertraits');
    expect(platformKind('environments')?.repo).toBe('fleet-np');
    expect(platformKind('nope')).toBeUndefined();
  });
  it('drops managed fields and last-applied', () => {
    const out = clean({ metadata: { name: 'x', managedFields: [{}], annotations: { 'kubectl.kubernetes.io/last-applied-configuration': '{}' } } });
    expect(out.metadata).toEqual({ name: 'x', annotations: undefined });
  });
});

describe('scaffolder changes', () => {
  it('lists new platform files in their kustomization', () => {
    const out = changes([{ path: 'traits/x.yaml', content: 'a' }], true);
    expect(out.map(c => c.path)).toEqual(['traits/x.yaml', 'traits/kustomization.yaml']);
    expect((out[1].content as (e?: string) => string)(undefined)).toContain('  - x.yaml');
    expect(changes([{ path: 'clusters/x.yaml', content: 'a' }], false)).toHaveLength(1);
  });
  it('reads application refs', () => {
    expect(applicationName('system:default/checkout')).toBe('checkout');
    expect(applicationName('checkout')).toBe('checkout');
  });
});
