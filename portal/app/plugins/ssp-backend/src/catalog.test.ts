import { toEntities } from './catalog';

const clusters = [
  { metadata: { name: 'payments-dv' }, spec: { team: 'payments', environment: 'dv', type: 'local-small', stack: 'np' }, status: { phase: 'Ready' } },
  { metadata: { name: 'shared-te' }, spec: { team: 'shared', environment: 'te', type: 'local-small', stack: 'np' } },
];
const applications = [{ metadata: { name: 'checkout' }, spec: { owner: { team: 'payments' }, clusterSets: ['team-payments'] } }];
const components = [
  { metadata: { name: 'api', namespace: 'app-checkout' }, spec: { type: 'web-service', traits: [{ name: 'autoscaler' }] } },
  { metadata: { name: 'stray', namespace: 'default' }, spec: { type: 'web-service' } },
];

describe('toEntities', () => {
  const entities = toEntities(clusters, applications, components, path => `http://git/ssp/fleet/src/branch/main/np/${path}`);
  const find = (kind: string, name: string) => entities.find(e => e.kind === kind && e.metadata.name === name) as any;

  it('maps clusters to Resources owned by their team, shared ones by the platform engineers', () => {
    expect(find('Resource', 'payments-dv').spec).toEqual({ type: 'kubernetes-cluster', owner: 'group:default/payments', lifecycle: 'experimental' });
    expect(find('Resource', 'payments-dv').metadata.links[0].url).toBe('http://git/ssp/fleet/src/branch/main/np/clusters/payments-dv.yaml');
    expect(find('Resource', 'shared-te').spec.owner).toBe('group:default/platform-engineers');
  });

  it('maps applications to Systems and components to Components of their System', () => {
    expect(find('System', 'checkout').spec.owner).toBe('group:default/payments');
    const c = find('Component', 'checkout-api');
    expect(c.spec.system).toBe('system:default/checkout');
    expect(c.metadata.annotations['ssp.io/component-type']).toBe('web-service');
    expect(c.metadata.annotations['ssp.io/traits']).toBe('autoscaler');
    expect(find('Component', 'default-stray')).toBeUndefined();
  });

  it('creates a Group per team, so a team page lists its clusters', () => {
    expect(entities.filter(e => e.kind === 'Group').map(e => e.metadata.name).sort()).toEqual(['payments', 'platform-engineers']);
  });
});
