import { ComponentReleases, Pipeline } from '../api';

/**
 * Layouts for the React Flow diagrams (promotion, cell). Pure functions: the pages render what
 * these return.
 */

/** Longest-path rank of every node: 0 for nodes nothing points at, then one more than the highest source. */
export function ranks(nodes: string[], edges: [string, string][]): Map<string, number> {
  const rank = new Map(nodes.map(n => [n, 0]));
  // Bellman-Ford style relaxation, bounded so that cycles end.
  for (let i = 0; i < nodes.length; i++) {
    let changed = false;
    for (const [s, t] of edges) {
      if (s === t || !rank.has(s) || !rank.has(t)) continue;
      const r = rank.get(s)! + 1;
      if (r > rank.get(t)! && r < nodes.length) {
        rank.set(t, r);
        changed = true;
      }
    }
    if (!changed) break;
  }
  return rank;
}

/** Columns by rank, rows in the given order: positions with top-left corners. */
export function grid(nodes: string[], rank: Map<string, number>, dx: number, dy: number): Map<string, { x: number; y: number }> {
  const rows = new Map<number, number>();
  const out = new Map<string, { x: number; y: number }>();
  for (const n of nodes) {
    const r = rank.get(n) ?? 0;
    const row = rows.get(r) ?? 0;
    rows.set(r, row + 1);
    out.set(n, { x: r * dx, y: row * dy });
  }
  return out;
}

/** The promotion edges of a pipeline: one per source and target. */
export function promotionEdges(p: Pipeline): { source: string; target: string; export: boolean }[] {
  return p.paths.flatMap(path => path.targets.map(t => ({
    source: path.source,
    target: t,
    export: !!path.export || !!p.environments.find(e => e.name === t)?.production,
  })));
}

export type CellComponent = {
  name: string;
  type: string;
  state: string;
  release?: string;
  endpoints: { name: string; visibility: string; type?: string; url: string }[];
};

export type CellCall = {
  from: string;
  /** A component of this application, or `application/component` of another one. */
  to: string;
  external: boolean;
  endpoint?: string;
  state?: string;
  url?: string;
  message?: string;
};

export type CellModel = {
  components: CellComponent[];
  calls: CellCall[];
  /** Other applications' components the cell calls. */
  outside: string[];
  /** Components with endpoints reachable from the internet, and from the organization. */
  internet: { component: string; endpoint: string; url: string }[];
  organization: { component: string; endpoint: string; url: string }[];
};

/**
 * One application as a cell (OpenChoreo's cell diagram) in one environment: its components, the
 * calls between them and out of the cell, and the endpoints others reach it through.
 */
export function cellModel(application: string, items: ComponentReleases[], env: string, stateOf: (b?: ComponentReleases['bindings'][number]) => string): CellModel {
  const components: CellComponent[] = [];
  const calls: CellCall[] = [];
  const internet: CellModel['internet'] = [];
  const organization: CellModel['organization'] = [];
  for (const c of items) {
    const name = c.component.metadata.name;
    const b = c.bindings.find(x => x.environment === env);
    const endpoints = b?.endpoints ?? [];
    components.push({ name, type: c.component.spec.type, state: stateOf(b), release: b?.release, endpoints });
    for (const e of endpoints) {
      if (e.visibility === 'external') internet.push({ component: name, endpoint: e.name, url: e.url });
      if (e.visibility === 'internal' || e.visibility === 'namespace') organization.push({ component: name, endpoint: e.name, url: e.url });
    }
    for (const x of b?.connections ?? []) {
      if (!x.component) continue;
      const external = !!x.application && x.application !== application;
      calls.push({
        from: name,
        to: external ? `${x.application}/${x.component}` : x.component,
        external,
        endpoint: x.endpoint,
        state: x.state,
        url: x.url,
        message: x.message,
      });
    }
  }
  const outside = Array.from(new Set(calls.filter(c => c.external).map(c => c.to))).sort();
  // A call to a component of this application that is not there (yet) is drawn outside the cell, too.
  const known = new Set(components.map(c => c.name));
  for (const c of calls.filter(x => !x.external && !known.has(x.to))) {
    if (!outside.includes(c.to)) outside.push(c.to);
  }
  return { components, calls, outside, internet, organization };
}
