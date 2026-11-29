import { productionView } from './production';

const binding = (name: string, status: any, env = 'pr') => ({
  metadata: { name, namespace: 'app-checkout' },
  spec: { component: name.replace(/-pr$/, ''), environment: env },
  status,
});

describe('productionView', () => {
  it('shows waiting releases first, with their reason', () => {
    const rows = productionView([
      binding('api-pr', {
        release: 'api-1',
        conditions: [{ type: 'Ready', status: 'True', reason: 'Available', message: 'api-1 runs on 1 cluster(s)' }],
        extensions: { 'supply-chain': { rebuild: { image: 'localhost:5000/checkout/api@sha256:a', reproducible: true } } },
        clusters: [{ name: 'payments-pr', state: 'Available' }],
      }),
      binding('web-pr', {
        release: 'web-1',
        pendingRelease: 'web-2',
        conditions: [{ type: 'Ready', status: 'False', reason: 'OutsideChangeWindow', message: 'web-2 waits' }],
      }),
      binding('api-te', { release: 'api-1' }, 'te'),
    ]);
    expect(rows.map(r => r.component)).toEqual(['web', 'api']);
    expect(rows[0]).toMatchObject({ state: 'OutsideChangeWindow', pendingRelease: 'web-2', release: 'web-1' });
    expect(rows[1]).toMatchObject({ state: 'Ready', reproducible: true, clusters: [{ name: 'payments-pr', state: 'Available' }] });
  });

  it('reports a failed rebuild', () => {
    const [row] = productionView([
      binding('api-pr', {
        conditions: [
          { type: 'Rendered', status: 'False', reason: 'RebuildFailed', message: 'the rebuild of api-2 failed' },
          { type: 'Ready', status: 'False', reason: 'Delivering', message: '' },
        ],
      }),
    ]);
    expect(row).toMatchObject({ state: 'RebuildFailed', message: 'the rebuild of api-2 failed' });
  });
});
