import { incidents } from './incidents';

describe('incidents', () => {
  it('reads alert, severity and summary from Incident events, newest first', () => {
    const out = incidents([
      { metadata: { namespace: 'app-shop' }, involvedObject: { name: 'api-dv' }, message: 'HighErrors (critical): 5xx above 5 %', count: 3, lastTimestamp: '2026-11-01T10:00:00Z' },
      { metadata: { namespace: 'app-shop' }, involvedObject: { name: 'api-te' }, message: 'something else', lastTimestamp: '2026-11-02T10:00:00Z' },
    ]);
    expect(out[0]).toMatchObject({ binding: 'api-te', alert: 'Incident', summary: 'something else', count: 1 });
    expect(out[1]).toMatchObject({ application: 'shop', alert: 'HighErrors', severity: 'critical', summary: '5xx above 5 %', count: 3 });
  });
});
