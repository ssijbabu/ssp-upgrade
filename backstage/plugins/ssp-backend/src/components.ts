import { overrideDiff } from './overrides';

/** Pure: groups releases and bindings under their component (plan weeks 7 and 8). */
export function componentsWithReleases(components: any[], releases: any[], bindings: any[], buildRuns: any[] = []) {
  // The production hub has no Components: releases arrive exported (releases-pr) and bindings name
  // them. A component that only its releases and bindings name still gets a view.
  const known = new Set(components.map(c => c.metadata?.name));
  const named = [...releases.map(r => r.spec?.component), ...bindings.map(b => b.spec?.component)]
    .filter((n): n is string => !!n && !known.has(n));
  const all = [
    ...components,
    ...[...new Set(named)].sort().map(name => ({ metadata: { name }, spec: {}, status: {}, exported: true })),
  ];
  return all.map(c => {
    const name = c.metadata.name;
    const mine = releases
      .filter(r => r.spec?.component === name)
      .sort((a, b) => String(b.metadata.creationTimestamp).localeCompare(String(a.metadata.creationTimestamp)))
      .map(r => ({
        name: r.metadata.name,
        created: r.metadata.creationTimestamp,
        image: r.spec?.workload?.container?.image,
        sourceCommit: r.spec?.sourceCommit,
        latest: r.metadata.name === c.status?.latestRelease,
      }));
    const names = new Set(mine.map(r => r.name));
    const myBindings = bindings
      .filter(b => b.spec?.component === name || names.has(b.status?.release) || names.has(b.spec?.release))
      .map(b => ({
        name: b.metadata.name,
        environment: b.spec?.environment,
        release: b.status?.release ?? b.spec?.release,
        follows: !b.spec?.release,
        state: b.spec?.state ?? 'Active',
        ready: (b.status?.conditions ?? []).find((x: any) => x.type === 'Ready'),
        clusters: b.status?.clusters ?? [],
        // Module sections (ADR-013): what modules add to the binding and report about it.
        specExtensions: b.spec?.extensions ?? {},
        statusExtensions: b.status?.extensions ?? {},
        endpoints: b.status?.extensions?.networking?.endpoints ?? [],
        traffic: b.spec?.extensions?.['progressive-delivery']?.traffic,
        overrides: overrideDiff(releases.find(r => r.metadata.name === (b.status?.release ?? b.spec?.release)), b),
        pendingRelease: b.status?.pendingRelease,
        line: b.spec?.extensions?.['production-stack']?.line,
        adopted: !!b.spec?.extensions?.['production-stack']?.adopt,
        connections: b.status?.extensions?.networking?.connections ?? [],
        history: b.status?.history ?? [],
      }));
    const builds = buildRuns
      .filter(r => r.spec?.component === name)
      .sort((a, b) => String(b.metadata.creationTimestamp).localeCompare(String(a.metadata.creationTimestamp)))
      .slice(0, 20)
      .map(r => ({
        name: r.metadata.name,
        revision: r.spec?.revision,
        phase: r.status?.phase ?? 'Pending',
        image: r.status?.image,
        message: r.status?.message,
        started: r.status?.startedAt ?? r.metadata.creationTimestamp,
        finished: r.status?.finishedAt,
      }));
    return { component: c, releases: mine, bindings: myBindings, builds };
  });
}
