import { ComponentReleases, Pipeline } from '../api';
import { cellModel, grid, promotionEdges, ranks } from './flow';

describe('ranks', () => {
  it('puts targets after their sources and survives cycles', () => {
    const r = ranks(['a', 'b', 'c', 'd'], [['a', 'b'], ['b', 'c'], ['a', 'c'], ['c', 'a']]);
    expect(r.get('d')).toBe(0);
    expect(r.get('b')! < r.get('c')!).toBe(true);
    expect(Math.max(...r.values())).toBeLessThan(4);
  });
  it('lays out columns by rank', () => {
    const pos = grid(['a', 'b', 'c'], new Map([['a', 0], ['b', 1], ['c', 1]]), 100, 50);
    expect(pos.get('c')).toEqual({ x: 100, y: 50 });
  });
});

describe('promotionEdges', () => {
  it('marks paths into production as exports', () => {
    const p: Pipeline = {
      environments: [{ name: 'dv', production: false }, { name: 'te', production: false }, { name: 'pr', production: true }],
      paths: [{ name: 'a', source: 'dv', targets: ['te'] }, { name: 'b', source: 'te', targets: ['pr'], export: true }],
    };
    expect(promotionEdges(p)).toEqual([
      { source: 'dv', target: 'te', export: false },
      { source: 'te', target: 'pr', export: true },
    ]);
  });
});

describe('cellModel', () => {
  const comp = (name: string, b: Partial<ComponentReleases['bindings'][number]>): ComponentReleases => ({
    component: { metadata: { name }, spec: { type: 'web-service' } },
    releases: [],
    builds: [],
    bindings: [{ name, environment: 'dv', follows: true, state: 'Active', clusters: [], overrides: [], endpoints: [], connections: [], history: [], ...b }],
  });
  it('splits calls inside and outside the cell, and ingress by visibility', () => {
    const m = cellModel('shop', [
      comp('web', {
        endpoints: [{ name: 'http', visibility: 'external', url: 'https://x' }],
        connections: [{ component: 'api', endpoint: 'http', state: 'Ready' }, { application: 'pay', component: 'gw', state: 'Pending' }],
      }),
      comp('api', { endpoints: [{ name: 'http', visibility: 'internal', url: 'http://api' }] }),
    ], 'dv', () => 'Ready');
    expect(m.components.map(c => c.name)).toEqual(['web', 'api']);
    expect(m.calls.map(c => [c.to, c.external])).toEqual([['api', false], ['pay/gw', true]]);
    expect(m.outside).toEqual(['pay/gw']);
    expect(m.internet).toEqual([{ component: 'web', endpoint: 'http', url: 'https://x' }]);
    expect(m.organization.map(o => o.component)).toEqual(['api']);
  });
});
