import crypto from 'node:crypto';
import { directUrl, discovery, moduleInfo, proxyPath, signUser } from './modules';

const experience = (module: string, data: Record<string, string>, bundle = false) => ({
  metadata: { labels: { 'ssp.io/module': module } },
  data,
  binaryData: bundle ? { 'bundle.js': Buffer.from('export default {}').toString('base64') } : undefined,
});

describe('modules', () => {
  it('lists Ready modules with their views, dropping views for slots the portal does not offer', () => {
    const modules = [
      { metadata: { name: 'core' }, spec: { enabled: true }, status: { phase: 'Ready' } },
      { metadata: { name: 'build' }, spec: { enabled: true, source: { version: '1.0.0' } }, status: { phase: 'Ready', observedVersion: '1.0.0' } },
      { metadata: { name: 'alerts' }, spec: { enabled: true }, status: { phase: 'Installing' } },
    ];
    const views = `apiVersion: portal.ssp.io/v1
kind: View
metadata: {name: build.tab}
spec: {slot: component.tab@v1, title: Build}
---
apiVersion: portal.ssp.io/v1
kind: View
metadata: {name: build.future}
spec: {slot: component.tab@v9, title: Later}
`;
    const out = discovery(modules, [experience('build', {
      'views.yaml': views,
      'module.json': JSON.stringify({ apiService: 'ssp-build', apiPort: 8080, apiBasePath: '/build/v1', apiNamespace: 'ssp-module-build' }),
    })]);
    expect(out.map(m => m.name)).toEqual(['build']);
    expect(out[0].views.map(v => v.metadata.name)).toEqual(['build.tab']);
    expect(out[0].api).toEqual({ service: 'ssp-build', port: 8080, basePath: '/build/v1', namespace: 'ssp-module-build' });
  });

  it('allows a coded bundle only when the module manager allowed it and the bundle exists', () => {
    const m = { metadata: { name: 'progressive-delivery' }, status: { phase: 'Ready' } };
    expect(moduleInfo(m, experience('progressive-delivery', { 'module.json': '{"allowCode": true}' }, true)).allowCode).toBe(true);
    expect(moduleInfo(m, experience('progressive-delivery', { 'module.json': '{"allowCode": false}' }, true)).allowCode).toBe(false);
    expect(moduleInfo(m, experience('progressive-delivery', { 'module.json': '{"allowCode": true}' }, false)).allowCode).toBe(false);
  });

  it('signs a user header modules can verify', () => {
    const key = Buffer.from('k'.repeat(48));
    const token = signUser(key, 'jane', ['sg-dev'], 1_000_000);
    const [h, c, s] = token.split('.');
    expect(crypto.createHmac('sha256', key).update(`${h}.${c}`).digest('base64url')).toBe(s);
    expect(JSON.parse(Buffer.from(c, 'base64url').toString())).toEqual({ sub: 'jane', groups: ['sg-dev'], exp: 1060 });
  });

  it('builds service-proxy paths and refuses path traversal', () => {
    const api = { service: 'ssp-build', port: 8080, basePath: '/build/v1', namespace: 'ssp-module-build' };
    expect(proxyPath(api, 'builds', 'a=1')).toBe('/api/v1/namespaces/ssp-module-build/services/http:ssp-build:8080/proxy/build/v1/builds?a=1');
    expect(() => proxyPath(api, '../../secrets', '')).toThrow();
    // In the hub: straight to the module's service.
    expect(directUrl(api, 'builds', 'a=1')).toBe('http://ssp-build.ssp-module-build.svc:8080/build/v1/builds?a=1');
    expect(() => directUrl(api, '../x', '')).toThrow();
  });
});
