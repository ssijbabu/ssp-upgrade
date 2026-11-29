import { ReactNode, useState } from 'react';
import { Dialog, DialogContent, DialogTitle } from '@material-ui/core';
import { Button, Callout, CodeSnippet, Icons, Link } from '../ui';
import { stringify } from 'yaml';
import { Pipeline } from '../api';
import { refreshAll } from '../live';

/** "5m", "3h", "2d" since a timestamp. */
export function age(ts?: string): string {
  if (!ts) return '';
  const s = (Date.now() - Date.parse(ts)) / 1000;
  if (s > 86400) return `${Math.floor(s / 86400)}d`;
  if (s > 3600) return `${Math.floor(s / 3600)}h`;
  if (s > 60) return `${Math.floor(s / 60)}m`;
  return `${Math.max(0, Math.floor(s))}s`;
}

/** Build phase as the status chips understand it. */
export function buildPhase(phase?: string): string {
  if (phase === 'Succeeded') return 'Ready';
  if (phase === 'Running') return 'Provisioning';
  return phase ?? 'Pending';
}

/**
 * The environments in promotion order (dv, te, ...): sources before their targets, production last.
 */
export function environmentOrder(p?: Pipeline): string[] {
  if (!p) return [];
  const names = p.environments.map(e => e.name);
  const incoming = new Map(names.map(n => [n, 0]));
  for (const path of p.paths) for (const t of path.targets) incoming.set(t, (incoming.get(t) ?? 0) + 1);
  const out: string[] = [];
  const queue = names.filter(n => (incoming.get(n) ?? 0) === 0).sort();
  while (queue.length) {
    const n = queue.shift()!;
    out.push(n);
    for (const path of p.paths.filter(x => x.source === n)) {
      for (const t of path.targets) {
        incoming.set(t, (incoming.get(t) ?? 1) - 1);
        if (incoming.get(t) === 0) queue.push(t);
      }
    }
  }
  const rest = names.filter(n => !out.includes(n));
  const production = new Set(p.environments.filter(e => e.production).map(e => e.name));
  return [...out, ...rest].sort((a, b) => Number(production.has(a)) - Number(production.has(b)));
}

/** The environments a release may be promoted to from `env`. */
export function nextEnvironments(p: Pipeline | undefined, env: string): string[] {
  return (p?.paths ?? []).filter(x => x.source === env).flatMap(x => x.targets);
}

/**
 * Runs a change the portal proposes as a pull request, and says what happened. Every action
 * (build excepted) is a pull request someone reviews: the portal never changes the hub directly.
 */
export function useAction(): [(label: string, fn: () => Promise<{ pullRequest?: string; name?: string } | void>) => Promise<void>, ReactNode] {
  const [state, setState] = useState<{ severity: 'success' | 'error' | 'info'; text: ReactNode }>();
  const run = async (label: string, fn: () => Promise<{ pullRequest?: string; name?: string } | void>) => {
    setState({ severity: 'info', text: `${label}…` });
    try {
      const r = await fn();
      refreshAll();
      setState({
        severity: 'success',
        text: r && r.pullRequest ? (
          <>
            {label}: pull request <Link to={r.pullRequest}>{r.pullRequest}</Link> opened. It applies once it is reviewed and merged.
          </>
        ) : (
          <>{label}: done{r && r.name ? ` (${r.name})` : ''}.</>
        ),
      });
    } catch (e: any) {
      setState({ severity: 'error', text: `${label}: ${e.message}` });
    }
  };
  const tone = state?.severity === 'success' ? 'ok' : state?.severity === 'error' ? 'error' : 'info';
  const node = state ? (
    <Callout tone={tone} onClose={() => setState(undefined)}>
      {state.text}
    </Callout>
  ) : null;
  return [run, node];
}

/** A button that shows an object's definition as YAML (as Git holds it). */
export const DefinitionButton = ({ title, object }: { title: string; object: unknown }) => {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button small onClick={() => setOpen(true)}>
        Definition
      </Button>
      <Dialog open={open} onClose={() => setOpen(false)} maxWidth="md" fullWidth>
        <DialogTitle>{title}</DialogTitle>
        <DialogContent>
          <CodeSnippet text={stringify(object)} language="yaml" showCopyCodeButton />
        </DialogContent>
      </Dialog>
    </>
  );
};

export { StatCard } from '../ui';

/** Says where the data on a page comes from when it is not available. */
export const Note = ({ children }: { children?: ReactNode }) => (children ? <Callout tone="info">{children}</Callout> : null);

/** A primary action in a page header (create, request, onboard). */
export const HeaderActionButton = ({ to, label }: { to: string; label: string }) => (
  <Button primary to={to} icon={Icons.plus}>
    {label}
  </Button>
);
