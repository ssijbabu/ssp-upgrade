import { newBinding, pipeline, withState } from './deploy';

describe('withState', () => {
  it('sets state in an existing binding and keeps the rest', () => {
    const existing = 'kind: ReleaseBinding\nspec:\n  component: api\n  environment: dv\n  overrides:\n    env: []\n';
    const out = withState(existing, 'api', 'dv', 'Undeploy');
    expect(out).toContain('spec:\n  state: Undeploy\n  component: api');
    expect(out).toContain('overrides:\n    env: []');
    expect(withState(out, 'api', 'dv', 'Active')).toContain('  state: Active');
    expect(withState(out, 'api', 'dv', 'Active').match(/state:/g)).toHaveLength(1);
    expect(withState('spec:\n  state: Active\n', 'api', 'dv', 'Undeploy')).toBe('spec:\n  state: Undeploy\n');
  });

  it('writes a new binding when there is none', () => {
    expect(withState(undefined, 'api', 'te', 'Undeploy')).toContain('name: api-te');
    expect(newBinding('api', 'dv')).toContain('environment: dv');
    expect(newBinding('api', 'dv')).not.toContain('release:');
  });
});

describe('pipeline', () => {
  const env = (name: string, production = false) => ({ metadata: { name }, spec: { production, stack: production ? 'pr' : 'np' } });
  it('adds production after the last environment, reached by export', () => {
    const p = pipeline([env('dv'), env('te')], [{ metadata: { name: 'dv-to-te' }, spec: { source: 'dv', targets: ['te'] } }], [env('pr', true)]);
    expect(p.environments.map(e => `${e.name}${e.production ? '*' : ''}`)).toEqual(['dv', 'te', 'pr*']);
    expect(p.paths).toEqual([
      { name: 'dv-to-te', source: 'dv', targets: ['te'] },
      { name: 'te-export', source: 'te', targets: ['pr'], export: true },
    ]);
  });
  it('stays as it is without a production hub', () => {
    expect(pipeline([env('dv')], [], []).paths).toEqual([]);
  });
});
