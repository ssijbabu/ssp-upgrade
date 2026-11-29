import { defaults, overrideDiff } from './overrides';

const release = {
  spec: {
    componentType: {
      spec: {
        environmentConfigs: {
          openAPIV3Schema: {
            type: 'object',
            properties: {
              replicas: { type: 'integer', default: 1 },
              resources: { type: 'object', default: {}, properties: { cpu: { type: 'string', default: '100m' }, memory: { type: 'string', default: '256Mi' } } },
            },
          },
        },
      },
    },
    traits: [{ name: 'autoscaler', spec: { environmentConfigs: { openAPIV3Schema: { type: 'object', properties: { enabled: { type: 'boolean', default: true }, maxReplicas: { type: 'integer' } } } } } }],
    traitInstances: [{ name: 'autoscaler' }],
    workload: { container: { env: [{ name: 'LOG_LEVEL', value: 'debug' }] } },
  },
};

describe('overrideDiff', () => {
  it('fills defaults like the engine', () => {
    expect(defaults(release.spec.componentType.spec.environmentConfigs.openAPIV3Schema, undefined, {})).toEqual({
      replicas: 1,
      resources: { cpu: '100m', memory: '256Mi' },
    });
  });

  it('lists each overridden field with the release default', () => {
    const rows = overrideDiff(release, {
      spec: { overrides: { parameters: { resources: { cpu: '50m' } }, traits: { autoscaler: { maxReplicas: 2 } }, env: [{ name: 'LOG_LEVEL', value: 'info' }, { name: 'NEW', value: 'x' }] } },
    });
    expect(rows).toEqual([
      { field: 'parameters.resources.cpu', releaseDefault: '100m', binding: '50m' },
      { field: 'traits.autoscaler.maxReplicas', releaseDefault: undefined, binding: 2 },
      { field: 'env.LOG_LEVEL', releaseDefault: 'debug', binding: 'info' },
      { field: 'env.NEW', releaseDefault: undefined, binding: 'x' },
    ]);
  });
});
