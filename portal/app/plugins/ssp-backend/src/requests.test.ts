import { requestStatus } from './requests';

describe('requestStatus', () => {
  it('shows an open pull request first, then what the hub reports', () => {
    // Only this stack's folder of the fleet repository counts (ADR-015).
    const prs = [
      { number: 7, title: 'Request', url: 'http://git/pulls/7', user: 'dev', files: ['np/clusters/payments-pr.yaml', 'README.md'], createdAt: '' },
      { number: 8, title: 'Production', url: 'http://git/pulls/8', user: 'dev', files: ['pr/clusters/payments-xx.yaml'], createdAt: '' },
    ];
    const clusters = [
      { metadata: { name: 'payments-dv' }, status: { phase: 'Ready', message: 'ok' } },
      { metadata: { name: 'payments-te' }, status: { phase: 'Provisioning' } },
    ];
    const apps = [
      { metadata: { name: 'checkout' }, status: { conditions: [{ type: 'Ready', status: 'False', message: 'waiting' }] } },
      { metadata: { name: 'gone', deletionTimestamp: 'x' }, status: {} },
    ];
    expect(requestStatus(prs, clusters, apps, 'np/').map(r => `${r.kind}/${r.name} ${r.stage}`)).toEqual([
      'application/checkout Onboarding',
      'application/gone Deleting',
      'cluster/payments-dv Ready',
      'cluster/payments-pr PullRequestOpen',
      'cluster/payments-te Provisioning',
    ]);
  });
});
