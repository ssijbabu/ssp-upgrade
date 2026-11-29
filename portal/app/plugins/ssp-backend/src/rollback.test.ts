import { previousRelease, rollbackBody } from './rollback';

describe('rollback', () => {
  const history = [
    { release: 'api-1', since: '2026-11-22T21:00:00Z' },
    { release: 'api-2', since: '2026-11-22T22:00:00Z' },
    { release: 'api-3', since: '2026-11-23T19:00:00Z' },
  ];

  it('finds the release before the current one', () => {
    expect(previousRelease({ status: { release: 'api-3', history } })).toEqual({ release: 'api-2', since: '2026-11-22T22:00:00Z' });
  });

  it('skips repeated entries of the current release', () => {
    expect(previousRelease({ status: { release: 'api-3', history: [...history, { release: 'api-3', since: 'x' }] } })?.release).toBe('api-2');
  });

  it('after a rollback, the previous one is the release rolled back from', () => {
    expect(previousRelease({ status: { release: 'api-2', history: [...history, { release: 'api-2', since: 'y' }] } })?.release).toBe('api-3');
  });

  it('has nothing for a first release or no history', () => {
    expect(previousRelease({ status: { release: 'api-1', history: history.slice(0, 1) } })).toBeUndefined();
    expect(previousRelease({ spec: { release: 'api-1' } })).toBeUndefined();
  });

  it('says how to undo it', () => {
    const body = rollbackBody({ component: 'api', environment: 'dv', from: 'api-3', to: 'api-2', production: false, follows: true });
    expect(body).toContain('back from api-3 to api-2');
    expect(body).toContain('no longer does');
    expect(rollbackBody({ component: 'api', environment: 'pr', to: 'api-2', production: true })).toContain('Operator');
  });
});
