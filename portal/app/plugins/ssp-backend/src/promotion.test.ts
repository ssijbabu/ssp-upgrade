import { pin, promotable, repoName } from './promotion';

describe('promotion', () => {
  it('pins a new or existing binding like the CLI', () => {
    expect(pin(undefined, 'api', 'te', 'api-2')).toContain('name: api-te\nspec:\n  component: api\n  environment: te\n  release: api-2');
    const existing = 'kind: ReleaseBinding\nspec:\n  environment: te\n  release: api-1\n  overrides: {}\n';
    expect(pin(existing, 'api', 'te', 'api-2')).toBe(existing.replace('api-1', 'api-2'));
    expect(pin('kind: X\nspec:\n  environment: te\n', 'api', 'te', 'api-2')).toBe('kind: X\nspec:\n  release: api-2\n  environment: te\n');
  });

  it('promotes only a release that is Ready in the source', () => {
    const paths = [{ spec: { source: 'dv', targets: ['te'] } }];
    const ready = { spec: { component: 'api', environment: 'dv' }, status: { release: 'api-2', conditions: [{ type: 'Ready', status: 'True' }] } };
    const sick = { ...ready, status: { release: 'api-2', conditions: [{ type: 'Ready', status: 'False', message: 'payments-dv Degraded' }] } };
    expect(promotable(paths, [ready], 'api', 'dv', 'te')).toEqual({ release: 'api-2' });
    expect(promotable(paths, [sick], 'api', 'dv', 'te').error).toBe('release api-2 is not healthy in dv: payments-dv Degraded');
    expect(promotable(paths, [ready], 'api', 'te', 'pr').error).toBe('no PromotionPath from te to pr');
    expect(repoName('http://gitea/ssp/checkout.git')).toBe('checkout');
  });
});

describe('pin keeps the file intact', () => {
  it('keeps the final newline', () => {
    const existing = 'spec:\n  component: api\n  release: api-1\n';
    expect(pin(existing, 'api', 'te', 'api-2')).toBe('spec:\n  component: api\n  release: api-2\n');
  });
});
