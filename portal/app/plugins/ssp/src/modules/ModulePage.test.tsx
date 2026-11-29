import { matchPath } from './ModulePage';

describe('matchPath', () => {
  it('takes the values of :name segments', () => {
    expect(matchPath('clusters/:cluster', 'clusters/payments-te')).toEqual({ cluster: 'payments-te' });
  });

  it('decodes values', () => {
    expect(matchPath('clusters/:cluster', 'clusters/a%20b')).toEqual({ cluster: 'a b' });
  });

  it('needs the same number of segments and the same fixed segments', () => {
    expect(matchPath('clusters/:cluster', 'clusters')).toBeUndefined();
    expect(matchPath('clusters/:cluster', 'clusters/a/b')).toBeUndefined();
    expect(matchPath('clusters/:cluster', 'builds/a')).toBeUndefined();
  });
});
