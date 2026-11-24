import { environmentOrder, nextEnvironments } from './common';
import { personaFromGroups } from '../persona';

const pipeline = {
  environments: [
    { name: 'pr', production: true },
    { name: 'te', production: false },
    { name: 'dv', production: false },
  ],
  paths: [
    { name: 'dv-to-te', source: 'dv', targets: ['te'] },
    { name: 'te-export', source: 'te', targets: ['pr'], export: true },
  ],
};

describe('environmentOrder', () => {
  it('orders by promotion paths, production last', () => {
    expect(environmentOrder(pipeline)).toEqual(['dv', 'te', 'pr']);
    expect(nextEnvironments(pipeline, 'te')).toEqual(['pr']);
    expect(environmentOrder(undefined)).toEqual([]);
  });
});

describe('personaFromGroups', () => {
  it('maps groups to personas', () => {
    expect(personaFromGroups(['user:default/ana', 'group:default/platform-engineers'])).toBe('platform-engineer');
    expect(personaFromGroups(['group:default/sre'])).toBe('sre');
    expect(personaFromGroups(['group:default/payments'])).toBeUndefined();
  });
});
