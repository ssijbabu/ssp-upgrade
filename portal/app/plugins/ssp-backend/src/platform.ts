/**
 * The platform's own objects (what platform engineers publish), where each lives in Git, and the
 * template that adds one. Every change is a pull request; Flux applies the merged repository.
 */
export type PlatformKind = {
  /** URL key, also the folder in its repository. */
  key: string;
  kind: string;
  plural: string;
  title: string;
  /** Repository by role (ADR-015): platform, or fleet (in the stack's folder). */
  repo: 'platform' | 'fleet';
  /** The folder has a kustomization.yaml listing its files (the platform repository). */
  kustomize: boolean;
  /** Backstage template that adds one. */
  template: string;
  description: string;
};

export const PLATFORM_KINDS: PlatformKind[] = [
  { key: 'cluster-types', kind: 'ClusterType', plural: 'clustertypes', title: 'Cluster types', repo: 'platform', kustomize: true, template: 'ssp-cluster-type', description: 'The cluster shapes teams can request: provider, sizes, versions, add-ons.' },
  { key: 'component-types', kind: 'ClusterComponentType', plural: 'clustercomponenttypes', title: 'Component types', repo: 'platform', kustomize: true, template: 'ssp-component-type', description: 'How a component becomes Kubernetes objects (web-service, worker, ...).' },
  { key: 'traits', kind: 'ClusterTrait', plural: 'clustertraits', title: 'Traits', repo: 'platform', kustomize: true, template: 'ssp-trait', description: 'Optional behaviour a component adds: autoscaling, alert rules, ...' },
  { key: 'endpoint-types', kind: 'ClusterEndpointType', plural: 'clusterendpointtypes', title: 'Endpoint types', repo: 'platform', kustomize: true, template: 'ssp-endpoint-type', description: 'Per protocol: how endpoints are exposed for each visibility.' },
  { key: 'resource-types', kind: 'ClusterResourceType', plural: 'clusterresourcetypes', title: 'Resource types', repo: 'platform', kustomize: true, template: 'ssp-resource-type', description: 'Managed resources components can use (postgres, ...).' },
  { key: 'build-templates', kind: 'BuildTemplate', plural: 'buildtemplates', title: 'Build templates', repo: 'platform', kustomize: true, template: 'ssp-build-template', description: 'Workflows that build and sign images, or run standalone jobs.' },
  { key: 'application-types', kind: 'ApplicationType', plural: 'applicationtypes', title: 'Application types', repo: 'platform', kustomize: true, template: 'ssp-application-type', description: 'How an application namespace is set up on each cluster.' },
  { key: 'environments', kind: 'Environment', plural: 'environments', title: 'Environments', repo: 'fleet', kustomize: false, template: 'ssp-environment', description: 'Where releases run (dv, te, ...), with gateways, alerting and change windows.' },
  { key: 'promotion-paths', kind: 'PromotionPath', plural: 'promotionpaths', title: 'Promotion paths', repo: 'fleet', kustomize: false, template: 'ssp-promotion-path', description: 'Which environment a release must be healthy in before the next.' },
];

export function platformKind(key: string): PlatformKind | undefined {
  return PLATFORM_KINDS.find(k => k.key === key);
}

/** An object without the noise of managedFields and the last-applied annotation, for display. */
export function clean(o: any): any {
  const { managedFields, ...metadata } = o?.metadata ?? {};
  const annotations = { ...(metadata.annotations ?? {}) };
  delete annotations['kubectl.kubernetes.io/last-applied-configuration'];
  return { ...o, metadata: { ...metadata, annotations: Object.keys(annotations).length ? annotations : undefined } };
}

/** The folder's kustomization.yaml with the file added to resources (unchanged when listed). */
export function withResource(existing: string | undefined, file: string): string {
  if (!existing || !existing.trim()) {
    return ['apiVersion: kustomize.config.k8s.io/v1beta1', 'kind: Kustomization', 'resources:', `  - ${file}`, ''].join('\n');
  }
  const lines = existing.split('\n');
  const start = lines.findIndex(l => /^resources:\s*$/.test(l));
  if (start < 0) {
    return `${existing.replace(/\n*$/, '\n')}resources:\n  - ${file}\n`;
  }
  let end = start + 1;
  while (end < lines.length && /^\s+-\s/.test(lines[end])) {
    if (lines[end].replace(/^\s+-\s+/, '').trim() === file) {
      return existing;
    }
    end++;
  }
  lines.splice(end, 0, `  - ${file}`);
  return lines.join('\n');
}
