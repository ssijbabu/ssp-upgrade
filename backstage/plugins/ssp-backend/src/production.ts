/**
 * The production view (plan week 12): what runs in pr and what waits, read-only. Production changes
 * only through releases-pr pull requests that an Operator approves.
 */
import { previousRelease } from './rollback';

export type ProductionRow = {
  application: string;
  component: string;
  /** What runs now. */
  release?: string;
  /** A release that is merged but does not run yet. */
  pendingRelease?: string;
  /** Ready, OutsideChangeWindow, WaitingForRebuild, RebuildFailed, Delivering, ... */
  state: string;
  message: string;
  rebuiltImage?: string;
  reproducible?: boolean;
  clusters: { name: string; state: string }[];
  /** The release it ran before the current one, the target of a rollback. */
  previousRelease?: string;
  /** Addresses per endpoint in production. */
  endpoints?: { name: string; visibility: string; type?: string; url: string }[];
  /** Resolved dependencies in production. */
  connections?: any[];
};

export type ProductionPullRequest = { number: number; title: string; url: string; user: string };

function condition(b: any, type: string): any | undefined {
  return (b.status?.conditions ?? []).find((c: any) => c.type === type);
}

/** One binding as a row: what runs, what waits, and why it is not Ready. */
export function bindingRow(b: any): ProductionRow & { environment: string; binding: string } {
  const ready = condition(b, 'Ready');
  const rendered = condition(b, 'Rendered');
  const failed = rendered && rendered.status === 'False';
  return {
    application: String(b.metadata?.namespace ?? '').replace(/^app-/, ''),
    component: b.spec?.component ?? b.metadata?.name,
    binding: b.metadata?.name,
    environment: b.spec?.environment,
    release: b.status?.release,
    pendingRelease: b.status?.pendingRelease,
    state: ready?.status === 'True' ? 'Ready' : (failed ? rendered.reason : ready?.reason) ?? 'Unknown',
    message: (failed ? rendered.message : ready?.message) ?? '',
    // Module status sections (v1beta2): supply-chain's rebuild, networking's endpoints.
    rebuiltImage: b.status?.extensions?.['supply-chain']?.rebuild?.image,
    reproducible: b.status?.extensions?.['supply-chain']?.rebuild?.reproducible,
    clusters: (b.status?.clusters ?? []).map((c: any) => ({ name: c.name, state: c.state })),
    previousRelease: previousRelease(b)?.release,
    endpoints: b.status?.extensions?.networking?.endpoints ?? [],
    connections: b.status?.extensions?.networking?.connections ?? [],
  };
}

const rank = (r: ProductionRow) => (r.pendingRelease ? 0 : r.state === 'Ready' ? 2 : 1);

/** One row per binding of an environment (all when omitted), waiting and unhealthy ones first. */
export function bindingRows(bindings: any[], environment?: string) {
  return bindings
    .filter(b => !environment || b.spec?.environment === environment)
    .map(bindingRow)
    .sort((a, b) => rank(a) - rank(b) || a.application.localeCompare(b.application) || a.component.localeCompare(b.component));
}

/** One row per production binding, waiting ones first. */
export function productionView(bindings: any[], environment = 'pr'): ProductionRow[] {
  return bindingRows(bindings, environment);
}
