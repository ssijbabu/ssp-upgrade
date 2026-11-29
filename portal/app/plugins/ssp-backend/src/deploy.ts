/**
 * Deploy and undeploy from the portal: the same binding files the application's repository holds
 * (deploy/bindings/<environment>/<component>.yaml), changed by pull request.
 */

export function bindingPath(component: string, environment: string): string {
  return `deploy/bindings/${environment}/${component}.yaml`;
}

/** A first binding: the environment follows the component's latest release. */
export function newBinding(component: string, environment: string): string {
  return [
    `# Deployed from Backstage: ${environment} follows ${component}'s latest release.`,
    'apiVersion: ssp.io/v1alpha1',
    'kind: ReleaseBinding',
    'metadata:',
    `  name: ${component}-${environment}`,
    'spec:',
    `  component: ${component}`,
    `  environment: ${environment}`,
    '',
  ].join('\n');
}

/** The binding with spec.state set (Active or Undeploy); other fields are kept. */
export function withState(existing: string | undefined, component: string, environment: string, state: 'Active' | 'Undeploy'): string {
  const base = existing && existing.trim() ? existing : newBinding(component, environment);
  const re = /^([ \t]+)state:[ \t]*\S+[ \t]*$/m;
  if (re.test(base)) {
    return base.replace(re, (_m, indent) => `${indent}state: ${state}`);
  }
  const spec = /^spec:\s*$/m.exec(base);
  if (!spec) {
    throw new Error('the binding file has no top-level spec:');
  }
  const at = spec.index + spec[0].length;
  return `${base.slice(0, at)}\n  state: ${state}${base.slice(at)}`;
}

export type Pipeline = {
  environments: { name: string; production: boolean; stack?: string }[];
  paths: { name: string; source: string; targets: string[]; export?: boolean }[];
};

/**
 * The deployment pipeline: the non-production hub's environments and promotion paths, then the
 * production hub's environments, reached by export (a releases-pr pull request) from the last
 * non-production environments (those no promotion path leaves).
 */
export function pipeline(envs: any[], paths: any[], productionEnvs: any[] = []): Pipeline {
  const out: Pipeline = {
    environments: envs.map(e => ({ name: e.metadata.name, production: !!e.spec?.production, stack: e.spec?.stack })),
    paths: paths.map(p => ({ name: p.metadata.name, source: p.spec?.source, targets: p.spec?.targets ?? [] })),
  };
  const known = new Set(out.environments.map(e => e.name));
  const prod = productionEnvs.filter(e => !known.has(e.metadata.name));
  if (prod.length === 0) {
    return out;
  }
  const sources = new Set(out.paths.map(p => p.source));
  const last = out.environments.filter(e => !e.production && !sources.has(e.name)).map(e => e.name);
  out.environments.push(...prod.map(e => ({ name: e.metadata.name, production: true, stack: e.spec?.stack })));
  for (const s of last) {
    out.paths.push({ name: `${s}-export`, source: s, targets: prod.map(e => e.metadata.name), export: true });
  }
  return out;
}
