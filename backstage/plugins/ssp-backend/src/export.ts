import { stringify } from 'yaml';

/**
 * Export to production from the portal (plan week 12): the same three files as
 * kubectl ssp release export, in a pull request to releases-pr that an Operator approves.
 * Keep in step with cli ReleaseCommands (same annotations and export schema).
 */
export const EXPORT_SCHEMA = '1';
const EXPORTED_FROM = 'ssp.io/exported-from';
const EXPORT_SCHEMA_ANNOTATION = 'ssp.io/export-schema';
const EXPORTED_IMAGE = 'ssp.io/exported-image';

export type ExportFiles = { path: string; content: string | ((existing: string | undefined) => string) }[];

/** The release as production applies it: spec unchanged, marked as exported, no status. */
export function exportedRelease(r: any, fromStack = 'np'): string {
  const annotations: Record<string, string> = {
    [EXPORTED_FROM]: fromStack,
    [EXPORT_SCHEMA_ANNOTATION]: EXPORT_SCHEMA,
  };
  const image = r.spec?.workload?.container?.image;
  if (image) {
    annotations[EXPORTED_IMAGE] = image;
  }
  const out = {
    apiVersion: 'ssp.io/v1alpha1',
    kind: 'ComponentRelease',
    metadata: { name: r.metadata.name, namespace: r.metadata.namespace, labels: r.metadata.labels, annotations },
    spec: r.spec,
  };
  return `# Exported from Backstage (as kubectl ssp release export); production rebuilds sourceCommit.\n${stringify(out)}`;
}

/** The production binding: new, or the existing file with only spec.release changed. */
export function exportedBinding(existing: string | undefined, ns: string, component: string, env: string, release: string): string {
  if (existing && existing.trim()) {
    const re = /^([ \t]+)release:[ \t]*\S+[ \t]*$/m;
    if (re.test(existing)) {
      return existing.replace(re, (_m, indent) => `${indent}release: ${release}`);
    }
  }
  return [
    '# Exported from Backstage (as kubectl ssp release export).',
    'apiVersion: ssp.io/v1alpha1',
    'kind: ReleaseBinding',
    'metadata:',
    `  name: ${component}-${env}`,
    `  namespace: ${ns}`,
    'spec:',
    `  component: ${component}`,
    `  environment: ${env}`,
    `  release: ${release}`,
    '',
  ].join('\n');
}

/** What the Operator reviews: source, build, health where it ran, target. */
export function evidence(r: any, source: any, build: any | undefined, application: string, from: string, to: string): string {
  const name = r.metadata.name;
  const lines = [
    `## Release ${name}`,
    '',
    '| | |',
    '|---|---|',
    `| Application | ${application} |`,
    `| Component | ${r.spec.component} |`,
    `| Source commit | \`${r.spec.sourceCommit}\` |`,
    `| Build | template \`${r.spec.build?.template}\`, path \`${r.spec.build?.path ?? '.'}\` |`,
    `| Image in ${from} | \`${r.spec.workload?.container?.image ?? ''}\` |`,
  ];
  if (build) {
    lines.push(`| Build run | ${build.metadata.name} on ${build.status?.cluster}, ${build.status?.startedAt} to ${build.status?.finishedAt} |`);
  }
  lines.push('| Signed by | the build runner\'s SPIFFE identity (keyless; checked by every cluster) |');
  lines.push(`| Target | environment \`${to}\`; production rebuilds the commit |`, '', `### Health in ${from}`, '');
  const ready = (source.status?.conditions ?? []).find((c: any) => c.type === 'Ready');
  lines.push(ready?.message ?? '', '', '| Cluster | State |', '|---|---|');
  for (const c of source.status?.clusters ?? []) {
    lines.push(`| ${c.name} | ${c.state} |`);
  }
  const since = (source.status?.history ?? []).filter((h: any) => h.release === name).pop();
  if (since) {
    lines.push('', `Running in ${from} since ${since.since}.`);
  }
  lines.push('', 'Approving merges the release; production applies it in its next change window, after rebuilding the commit.', '');
  return lines.join('\n');
}

/**
 * The files of an export, or why the release cannot go: it must record its commit, build and
 * repository (production rebuilds it) and run Ready in `from`.
 */
export function exportFiles(opts: {
  application: string; release: any; bindings: any[]; builds: any[]; repositoryUrl?: string; from: string; to: string;
}): { files?: ExportFiles; evidence?: string; error?: string } {
  const { application, release: r, bindings, builds, from, to } = opts;
  const spec = { ...r.spec, build: r.spec?.build ? { ...r.spec.build } : undefined };
  if (spec.build && !spec.build.repository && opts.repositoryUrl) {
    spec.build.repository = opts.repositoryUrl;
  }
  if (!spec.sourceCommit || !spec.build || !spec.build.repository) {
    return { error: `release ${r.metadata.name} has no recorded commit, build or repository, so production cannot rebuild it` };
  }
  const name = r.metadata.name;
  const source = bindings.find(b => b.spec?.environment === from && b.status?.release === name);
  const ready = (source?.status?.conditions ?? []).find((c: any) => c.type === 'Ready');
  if (!source || ready?.status !== 'True') {
    return { error: `release ${name} is not running Ready in ${from}` };
  }
  const build = builds.find(b => b.spec?.revision === spec.sourceCommit && b.status?.phase === 'Succeeded');
  const release = { ...r, spec };
  const ns = `app-${application}`;
  const dir = `apps/${application}/`;
  const ev = evidence(release, source, build, application, from, to);
  return {
    evidence: ev,
    files: [
      // Releases are immutable: an earlier export of the same release stays as it is.
      { path: `${dir}releases/${name}.yaml`, content: existing => existing ?? exportedRelease(release) },
      { path: `${dir}bindings/${spec.component}-${to}.yaml`, content: existing => exportedBinding(existing, ns, spec.component, to, name) },
      { path: `${dir}evidence/${name}.md`, content: ev },
    ],
  };
}
