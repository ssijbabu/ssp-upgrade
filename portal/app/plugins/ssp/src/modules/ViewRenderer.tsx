// Renders declarative module views (ADR-014) with the portal's design system. A view names its data
// (module API paths, refreshed by notices and on an interval) and lays it out in blocks. Module
// code never runs here; coded bundles have their own loader (bundles.tsx).
import { ReactNode, useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useApi } from '@backstage/core-plugin-api';
import { ModuleViewDef, sspApiRef } from '../api';
import { NOTICE_EVENT, Notice, refreshAll, useLive } from '../live';
import { Button, Callout, EmptyState, Icons, InfoCard, Link, LogViewer, Progress, ResponseErrorPanel, Segmented, StatusBadge, Table, Tag } from '../ui';
import { age, useAction } from '../components/common';
import { get, holds, interpolate, interpolatePath } from './expr';

/** What a slot gives its views: application, component, environment, binding, cluster, ... */
export type SlotContext = Record<string, any>;

type DataDef = NonNullable<ModuleViewDef['spec']['data']>[string];

/** One data source of a view, live: refreshed on its notices and its interval. */
function useViewData(module: string, def: DataDef, scope: SlotContext) {
  const api = useApi(sspApiRef);
  const path = interpolatePath(def.api, scope);
  const interval = (def.live?.interval ?? 30) * 1000;
  const data = useLive(() => api.moduleCall(module, 'GET', path), [api, module, path], interval);
  const { retry } = data;
  const kinds = def.live?.notices ?? [];
  useEffect(() => {
    if (!kinds.length) return undefined;
    const on = (e: Event) => {
      const notices = (e as CustomEvent<Notice[]>).detail ?? [];
      if (notices.some(n => kinds.includes(n.kind) || n.module === module)) retry();
    };
    window.addEventListener(NOTICE_EVENT, on);
    return () => window.removeEventListener(NOTICE_EVENT, on);
  }, [retry, module, kinds.join(',')]); // eslint-disable-line react-hooks/exhaustive-deps
  return data;
}

/** Loads every data source of a view, then renders its layout. */
const DataScope = ({ module, data, scope, children }: {
  module: string; data: Record<string, DataDef>; scope: SlotContext; children: (scope: SlotContext, state: { loading: boolean; error?: Error }) => ReactNode;
}) => {
  const keys = Object.keys(data);
  if (keys.length === 0) return <>{children(scope, { loading: false })}</>;
  const [first, ...rest] = keys;
  return (
    <One module={module} name={first} def={data[first]} scope={scope}>
      {(s1, st1) => (
        <DataScope module={module} data={Object.fromEntries(rest.map(k => [k, data[k]]))} scope={s1}>
          {(s2, st2) => children(s2, { loading: st1.loading || st2.loading, error: st1.error ?? st2.error })}
        </DataScope>
      )}
    </One>
  );
};

const One = ({ module, name, def, scope, children }: {
  module: string; name: string; def: DataDef; scope: SlotContext; children: (scope: SlotContext, state: { loading: boolean; error?: Error }) => ReactNode;
}) => {
  const d = useViewData(module, def, scope);
  return <>{children({ ...scope, [name]: d.value }, { loading: d.loading, error: d.error })}</>;
};

/** The parameters a view asks the user for (environment, period), kept in the URL. */
function useParams(view: ModuleViewDef, ctx: SlotContext): [Record<string, string>, ReactNode] {
  const [search, setSearch] = useSearchParams();
  const params: Record<string, string> = {};
  const controls: ReactNode[] = [];
  for (const p of view.spec.params ?? []) {
    const options = p.type === 'environment' ? ['', ...((ctx.environments as string[]) ?? [])] : p.options ?? [];
    const value = search.get(p.name) ?? p.default ?? options[0] ?? '';
    params[p.name] = value;
    controls.push(
      <Segmented
        key={p.name}
        value={value}
        onChange={(v: string) => {
          const next = new URLSearchParams(search);
          next.set(p.name, v);
          setSearch(next, { replace: true });
        }}
        options={options.map(o => ({ value: o, label: o || 'All environments' }))}
      />,
    );
  }
  return [params, controls.length ? <div className="ssp-row" style={{ gap: 12, marginBottom: 12 }}>{controls}</div> : null];
}

/** A whole view. */
export const ModuleView = ({ view, ctx }: { view: ModuleViewDef & { module: string }; ctx: SlotContext }) => {
  const [params, controls] = useParams(view, ctx);
  const [search] = useSearchParams();
  const scope = useMemo(() => {
    const s: SlotContext = { ...ctx, ...params };
    search.forEach((v, k) => {
      if (!(k in s)) s[k] = v;
    });
    return s;
  }, [ctx, params, search]);
  if (!holds(view.spec.when, scope)) return null;
  return (
    <>
      {controls}
      <DataScope module={view.module} data={view.spec.data ?? {}} scope={scope}>
        {(s, st) => <Blocks blocks={view.spec.layout ?? []} scope={s} module={view.module} state={st} />}
      </DataScope>
    </>
  );
};

const Blocks = ({ blocks, scope, module, state }: { blocks: any[]; scope: SlotContext; module: string; state: { loading: boolean; error?: Error } }) => (
  <>
    {blocks.map((b, i) => (
      <Block key={i} b={b} scope={scope} module={module} state={state} />
    ))}
  </>
);

/** Rows of a block: `from` (a data name, a path, or `$context.path`), flattened and filtered. */
function rows(b: any, scope: SlotContext): any[] {
  const from = String(b.from ?? '');
  let v = from.startsWith('$context.') ? get(scope, from.substring(9)) : get(scope, from);
  if (v === undefined || v === null) return [];
  let list: any[] = Array.isArray(v) ? v : Array.isArray(v?.items) ? v.items : [v];
  if (b.flatten) {
    list = list.flatMap(r => (get(r, b.flatten) ?? []).map((x: any) => ({ ...r, ...x })));
  }
  if (b.filter) {
    const cond = interpolate(b.filter, scope);
    list = list.filter(r => holds(String(cond), { ...scope, ...r }));
  }
  return list;
}

/** A value with its format. */
const Value = ({ value, format }: { value: any; format?: string }) => {
  if (format === 'acceptance') {
    // A cluster's spec.accepted: only false waits; not set means it was accepted before the field.
    return value === false || value === 'false'
      ? <StatusBadge tone="warn" label="Waiting for acceptance" />
      : <StatusBadge tone="ok" label="Accepted" />;
  }
  if (value === undefined || value === null || value === '') return <span className="ssp-muted">—</span>;
  switch (format) {
    case 'code':
      return <code style={{ fontSize: 12 }}>{String(value)}</code>;
    case 'short':
      return <code>{String(value).substring(0, 12)}</code>;
    case 'status':
      return <StatusBadge phase={value === true ? 'True' : value === false ? 'False' : String(value)} />;
    case 'severity': {
      const s = String(value).toLowerCase();
      return <StatusBadge tone={s === 'critical' || s === 'error' ? 'error' : s === 'warning' ? 'warn' : 'info'} label={s[0].toUpperCase() + s.slice(1)} />;
    }
    case 'relative-time':
      return <span title={String(value)}>{age(String(value))}</span>;
    case 'bytes': {
      const n = Number(value);
      const units = ['B', 'KiB', 'MiB', 'GiB'];
      let i = 0;
      let x = n;
      while (x >= 1024 && i < units.length - 1) {
        x /= 1024;
        i++;
      }
      return <>{`${x.toFixed(i ? 1 : 0)} ${units[i]}`}</>;
    }
    case 'url':
      return <Link to={String(value)}>{String(value)}</Link>;
    default:
      return <>{typeof value === 'object' ? JSON.stringify(value) : String(value)}</>;
  }
};

const Block = ({ b, scope, module, state }: { b: any; scope: SlotContext; module: string; state: { loading: boolean; error?: Error } }) => {
  if (b.when && !holds(b.when, scope)) return null;
  const title = b.title ? interpolate(b.title, scope) : undefined;
  if (state.error && ['table', 'facts', 'logs', 'chart', 'graph'].includes(b.type)) {
    return <ResponseErrorPanel error={state.error} />;
  }
  switch (b.type) {
    case 'table': {
      const data = rows(b, scope);
      return (
        <Table<any>
          title={title}
          isLoading={state.loading && data.length === 0}
          options={{ paging: data.length > 20, pageSize: 20, search: data.length > 10 }}
          emptyContent={<EmptyState>{interpolate(b.empty ?? 'Nothing here yet.', scope)}</EmptyState>}
          columns={(b.columns ?? []).map((c: any) => ({
            title: c.title,
            sortValue: (r: any) => String(interpolate(c.value, { ...scope, ...r }) ?? ''),
            render: (r: any) => {
              const v = interpolate(c.value, { ...scope, ...r });
              const cell = <Value value={v} format={c.format} />;
              return c.link ? <Link to={String(interpolate(c.link, { ...scope, ...r }))}>{cell}</Link> : cell;
            },
          }))}
          data={data}
        />
      );
    }
    case 'facts': {
      const r = rows(b, scope)[0];
      if (!r) return state.loading ? <Progress /> : <span className="ssp-muted ssp-small">{interpolate(b.empty ?? '', scope)}</span>;
      return (
        <div className="ssp-facts">
          {title && <h4>{title}</h4>}
          {(b.items ?? []).map((it: any, i: number) => (
            <div key={i} className="ssp-env-fact">
              <span className="ssp-muted">{it.label}</span>
              <span><Value value={interpolate(it.value, { ...scope, ...r })} format={it.format} /></span>
            </div>
          ))}
        </div>
      );
    }
    case 'status':
      return <StatusBadge phase={String(interpolate(b.value, scope) ?? '')} />;
    case 'logs': {
      const data = rows(b, scope);
      if (state.loading && data.length === 0) return <Progress />;
      if (data.length === 0) return <EmptyState>{interpolate(b.empty ?? 'No logs.', scope)}</EmptyState>;
      const text = data
        .map(l => (typeof l === 'string' ? l : l.log !== undefined ? `==> ${l.pod ?? ''} ${l.container ?? ''}\n${l.log}` : `${l.time ?? ''} ${l.environment ?? ''} ${l.pod ?? ''} ${l.line ?? ''}`))
        .join('\n');
      return (
        <InfoCard title={title}>
          <LogViewer text={text} />
        </InfoCard>
      );
    }
    case 'chart': {
      const data = rows(b, scope);
      const points = data.map(r => ({ x: String(interpolate(b.x, { ...scope, ...r }) ?? ''), y: Number(interpolate(b.y, { ...scope, ...r }) ?? 0) }));
      const max = Math.max(1e-9, ...points.map(p => p.y));
      return (
        <InfoCard title={title}>
          {points.length === 0 && <span className="ssp-muted ssp-small">No data.</span>}
          {points.map(p => (
            <div key={p.x} className="ssp-bar-row" style={{ display: 'grid', gridTemplateColumns: '180px 1fr 110px', gap: 12, alignItems: 'center', margin: '6px 0' }}>
              <span className="ssp-mono ssp-small">{p.x}</span>
              <span style={{ background: 'var(--ssp-accent-bg, #e8f0ff)', borderRadius: 4, height: 10 }}>
                <span style={{ display: 'block', height: 10, borderRadius: 4, width: `${(p.y / max) * 100}%`, background: 'var(--ssp-accent, #3b6cf6)' }} />
              </span>
              <span className="ssp-small"><Value value={p.y} format={b.format} /></span>
            </div>
          ))}
        </InfoCard>
      );
    }
    case 'graph': {
      const data = rows(b, scope);
      return (
        <InfoCard title={title}>
          {data.length === 0 && <span className="ssp-muted ssp-small">Nothing to draw.</span>}
          {data.map((r, i) => (
            <div key={i} className="ssp-row" style={{ gap: 8, margin: '4px 0' }}>
              <Tag>{String(interpolate(b.source, { ...scope, ...r }))}</Tag>
              <span className="ssp-muted">→ {String(interpolate(b.label ?? '', { ...scope, ...r }))} →</span>
              <Tag>{String(interpolate(b.target, { ...scope, ...r }))}</Tag>
              <Value value={interpolate(b.state, { ...scope, ...r })} format="status" />
            </div>
          ))}
        </InfoCard>
      );
    }
    case 'actions':
      return <Actions items={b.items ?? []} scope={scope} module={module} />;
    case 'callout':
      return <Callout tone={b.tone ?? 'info'} title={title}>{interpolate(b.text ?? '', scope)}</Callout>;
    case 'markdown':
      return <div className="ssp-markdown" style={{ whiteSpace: 'pre-wrap' }}>{interpolate(b.text ?? '', scope)}</div>;
    case 'section':
      return (
        <InfoCard title={title}>
          <Blocks blocks={b.layout ?? b.blocks ?? []} scope={scope} module={module} state={state} />
        </InfoCard>
      );
    case 'columns':
      return (
        <div className="ssp-grid">
          {(b.layout ?? b.blocks ?? []).map((c: any, i: number) => (
            <div key={i} className={`ssp-col-${b.span ?? 6}`}>
              <Block b={c} scope={scope} module={module} state={state} />
            </div>
          ))}
        </div>
      );
    case 'tabs':
      return <Tabs tabs={b.tabs ?? []} scope={scope} module={module} state={state} />;
    case 'detail': {
      const value = scope[b.param];
      if (!value) return null;
      return (
        <div style={{ marginTop: 16 }}>
          <DataScope module={module} data={b.data ?? {}} scope={scope}>
            {(s, st) => <Blocks blocks={b.layout ?? []} scope={s} module={module} state={st} />}
          </DataScope>
        </div>
      );
    }
    default:
      return <Callout tone="warn">Unknown block {String(b.type)} in a view of module {module}.</Callout>;
  }
};

const Tabs = ({ tabs, scope, module, state }: { tabs: any[]; scope: SlotContext; module: string; state: { loading: boolean; error?: Error } }) => {
  const [active, setActive] = useState(0);
  return (
    <>
      <Segmented value={String(active)} onChange={(v: string) => setActive(Number(v))} options={tabs.map((t, i) => ({ value: String(i), label: t.title }))} />
      <Blocks blocks={tabs[active]?.layout ?? []} scope={scope} module={module} state={state} />
    </>
  );
};

/** Buttons that call the module's API (as the user), then refresh every live view. */
const Actions = ({ items, scope, module }: { items: any[]; scope: SlotContext; module: string }) => {
  const api = useApi(sspApiRef);
  const [run, message] = useAction();
  const [busy, setBusy] = useState<number>();
  return (
    <div style={{ margin: '8px 0' }}>
      <div className="ssp-row" style={{ gap: 8 }}>
        {items.map((it, i) => it.to ? (
          // A link to a portal page (a form, for example) instead of a call to the module's API.
          <Button key={i} small primary={i === 0} icon={(Icons as any)[it.icon] ?? undefined} to={String(interpolate(it.to, scope))}>
            {interpolate(it.label, scope)}
          </Button>
        ) : (
          <Button
            key={i}
            small
            primary={i === 0}
            icon={(Icons as any)[it.icon] ?? undefined}
            disabled={busy !== undefined}
            onClick={async () => {
              if (it.confirm && !window.confirm(String(interpolate(it.confirm, scope)))) return;
              setBusy(i);
              const body = it.action.body === undefined ? undefined : JSON.parse(String(interpolate(JSON.stringify(it.action.body), scope)));
              await run(String(interpolate(it.label, scope)), () => api.moduleCall(module, it.action.method ?? 'POST', interpolatePath(it.action.api, scope), body));
              setBusy(undefined);
              refreshAll();
            }}
          >
            {interpolate(it.label, scope)}
          </Button>
        ))}
      </div>
      {message}
    </div>
  );
};
