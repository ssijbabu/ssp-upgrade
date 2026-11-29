import { edits } from './scaffolder';

describe('edits', () => {
  const run = (existing: string | undefined, set: Record<string, unknown>) => {
    const [change] = edits([{ path: 'clusters/payments-te.yaml', set }]);
    return (change.content as (e: string | undefined) => string)(existing);
  };

  it('sets a field and keeps the rest of the file and its comments', () => {
    const file = '# Requested through Backstage\napiVersion: clusters.ssp.io/v1beta2\nkind: KubernetesCluster\nspec:\n  team: payments\n  accepted: false\n';
    expect(run(file, { 'spec.accepted': true })).toBe(
      '# Requested through Backstage\napiVersion: clusters.ssp.io/v1beta2\nkind: KubernetesCluster\nspec:\n  team: payments\n  accepted: true\n',
    );
  });

  it('adds a field that is not there yet', () => {
    expect(run('spec:\n  team: payments\n', { 'spec.accepted': true })).toBe('spec:\n  team: payments\n  accepted: true\n');
  });

  it('refuses a file that does not exist', () => {
    expect(() => run(undefined, { 'spec.accepted': true })).toThrow('clusters/payments-te.yaml is not in the repository');
  });
});
