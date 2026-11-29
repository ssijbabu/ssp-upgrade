import { get, holds, interpolate } from './expr';

describe('view expressions', () => {
  const scope = {
    component: 'checkout-api',
    status: { conditions: [{ type: 'Available', status: 'True' }, { type: 'Degraded', status: 'False' }] },
    builds: [{ name: 'b1', phase: 'Succeeded' }],
    binding: { status: { extensions: { 'progressive-delivery': { canaryWeight: 10 } } } },
  };

  it('reads paths, list items by index and by field', () => {
    expect(get(scope, 'builds[0].name')).toBe('b1');
    expect(get(scope, 'status.conditions[type=Available].status')).toBe('True');
    expect(get(scope, 'binding.status.extensions.progressive-delivery.canaryWeight')).toBe(10);
  });

  it('interpolates, keeping the type of a single value', () => {
    expect(interpolate('{builds[0].phase} build', scope)).toBe('Succeeded build');
    expect(interpolate('{binding.status.extensions.progressive-delivery.canaryWeight}', scope)).toBe(10);
    expect(interpolate('{missing}', scope)).toBeUndefined();
  });

  it('evaluates conditions', () => {
    expect(holds("component == 'checkout-api'", scope)).toBe(true);
    expect(holds('binding.status.extensions.progressive-delivery != null', scope)).toBe(true);
    expect(holds('binding.status.extensions.supply-chain != null', scope)).toBe(false);
    expect(holds("component == 'x' || builds[0].phase == 'Succeeded'", scope)).toBe(true);
    expect(holds('', scope)).toBe(true);
  });
});
