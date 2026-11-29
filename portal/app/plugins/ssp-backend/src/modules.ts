/**
 * Modules in the portal (ADR-014): the discovery document (which modules are enabled, with their
 * views, forms and API), the proxy to module APIs with a signed user header, and coded bundles.
 * Module views run no code in the portal; the proxy is the only way the browser reaches a module.
 */
import crypto from 'node:crypto';
import { parseAllDocuments } from 'yaml';

export type ModuleInfo = {
  name: string;
  version?: string;
  phase?: string;
  displayName?: string;
  description?: string;
  api?: { service: string; port: number; basePath?: string; namespace: string };
  allowCode: boolean;
  views: any[];
  forms: any[];
  commands?: any;
  docs: Record<string, string>;
};

/** The supported slots and their versions (05 Portal extensions). */
export const SLOTS: Record<string, string[]> = {
  'nav.item': ['v1'], page: ['v1'], 'home.card': ['v1'], 'application.section': ['v1'],
  'component.tab': ['v1'], 'component.overview.card': ['v1'], 'environment.card.fact': ['v1'],
  'environment.card.action': ['v1'], 'release.row.fact': ['v1'], 'cluster.tab': ['v1'],
  'platform.section': ['v1'], 'create.template': ['v1'], 'header.action': ['v1'],
};

function yamlDocs(text: string | undefined): any[] {
  if (!text) return [];
  return parseAllDocuments(text).map(d => d.toJS()).filter(Boolean);
}

/** One module from its Module object and its experience ConfigMap (written by the module manager). */
export function moduleInfo(module: any, experience: any | undefined): ModuleInfo {
  const data = experience?.data ?? {};
  let info: any = {};
  try {
    info = JSON.parse(data['module.json'] ?? '{}');
  } catch {
    info = {};
  }
  const views = yamlDocs(data['views.yaml']).filter(v => {
    const [slot, version] = String(v?.spec?.slot ?? '').split('@');
    return SLOTS[slot]?.includes(version ?? 'v1');
  });
  const docs: Record<string, string> = {};
  for (const [k, v] of Object.entries<string>(data)) {
    if (k.startsWith('doc.')) docs[k.substring(4)] = v;
  }
  return {
    name: module.metadata.name,
    version: module.status?.observedVersion ?? module.spec?.source?.version,
    phase: module.status?.phase,
    displayName: info.displayName ?? module.metadata.name,
    description: info.description,
    api: info.apiService
      ? { service: info.apiService, port: info.apiPort ?? 8080, basePath: info.apiBasePath, namespace: info.apiNamespace }
      : undefined,
    allowCode: !!info.allowCode && !!experience?.binaryData?.['bundle.js'],
    views,
    forms: yamlDocs(data['forms.yaml']),
    commands: yamlDocs(data['commands.yaml'])[0],
    docs,
  };
}

/** The discovery document: Ready modules only, core first. */
export function discovery(modules: any[], experiences: any[]): ModuleInfo[] {
  const byModule = new Map<string, any>();
  for (const cm of experiences) {
    const m = cm.metadata?.labels?.['ssp.io/module'];
    if (m) byModule.set(m, cm);
  }
  return modules
    .filter(m => m.metadata?.name !== 'core' && m.spec?.enabled !== false && m.status?.phase === 'Ready')
    .map(m => moduleInfo(m, byModule.get(m.metadata.name)))
    .sort((a, b) => a.name.localeCompare(b.name));
}

/**
 * The user header modules trust (ADR-014): a compact JWS (HS256) with sub, groups and a 60-second
 * expiry, signed with the key in Secret ssp-portal-user-signing.
 */
export function signUser(key: Buffer, user: string, groups: string[], now = Date.now()): string {
  const enc = (o: unknown) => Buffer.from(JSON.stringify(o)).toString('base64url');
  const head = enc({ alg: 'HS256', typ: 'JWT' });
  const claims = enc({ sub: user, groups, exp: Math.floor(now / 1000) + 60 });
  const sig = crypto.createHmac('sha256', key).update(`${head}.${claims}`).digest('base64url');
  return `${head}.${claims}.${sig}`;
}

/** The path of a module API request through the hub's service proxy. */
/** The module API's in-cluster address (the portal running in the hub calls it directly). */
export function directUrl(api: NonNullable<ModuleInfo['api']>, rest: string, query: string): string {
  const path = proxyPath(api, rest, query);
  return `http://${api.service}.${api.namespace}.svc:${api.port}${path.substring(path.indexOf('/proxy') + '/proxy'.length)}`;
}

export function proxyPath(api: NonNullable<ModuleInfo['api']>, rest: string, query: string): string {
  const base = api.basePath ?? '';
  const tail = rest.startsWith('/') ? rest : `/${rest}`;
  if (tail.includes('..')) {
    throw new Error('invalid path');
  }
  return `/api/v1/namespaces/${api.namespace}/services/http:${api.service}:${api.port}/proxy${base}${tail}${query ? `?${query}` : ''}`;
}
