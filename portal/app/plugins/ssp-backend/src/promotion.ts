/**
 * Promotion (plan week 9), shared by the Backstage "Promote" button: the same rules and the same
 * file edit as kubectl ssp promote.
 */

/** The target binding file pinned to a release: new, or the existing one with only spec.release changed. */
export function pin(existing: string | undefined, component: string, env: string, release: string): string {
  if (!existing || !existing.trim()) {
    return [
      '# Promoted from Backstage: ' + env + ' runs the release that is healthy in the previous environment.',
      'apiVersion: ssp.io/v1alpha1',
      'kind: ReleaseBinding',
      'metadata:',
      `  name: ${component}-${env}`,
      'spec:',
      `  component: ${component}`,
      `  environment: ${env}`,
      `  release: ${release}`,
      '',
    ].join('\n');
  }
  const re = /^([ \t]+)release:[ \t]*\S+[ \t]*$/m;
  if (re.test(existing)) {
    return existing.replace(re, (_m, indent) => `${indent}release: ${release}`);
  }
  const spec = /^spec:\s*$/m.exec(existing);
  if (!spec) throw new Error('the binding file has no top-level spec:');
  const at = spec.index + spec[0].length;
  return `${existing.slice(0, at)}\n  release: ${release}${existing.slice(at)}`;
}

/** The release to promote from a source binding, or why it cannot be. */
export function promotable(paths: any[], bindings: any[], component: string, from: string, to: string): { release?: string; error?: string } {
  if (!paths.some(p => p.spec?.source === from && (p.spec?.targets ?? []).includes(to))) {
    return { error: `no PromotionPath from ${from} to ${to}` };
  }
  const source = bindings.find(b => b.spec?.environment === from && (b.spec?.component === component || String(b.status?.release ?? '').startsWith(`${component}-`)));
  const release = source?.status?.release;
  if (!release) return { error: `${component} does not run in ${from}` };
  const ready = (source.status?.conditions ?? []).find((c: any) => c.type === 'Ready');
  if (ready?.status !== 'True') return { error: `release ${release} is not healthy in ${from}: ${ready?.message ?? 'no status'}` };
  return { release };
}

/** "checkout" from http://gitea.../ssp/checkout.git */
export function repoName(url: string): string {
  return url.replace(/\.git$/, '').split('/').filter(Boolean).pop() ?? '';
}
