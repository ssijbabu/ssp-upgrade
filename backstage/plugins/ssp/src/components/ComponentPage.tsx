import { ReactNode, useEffect, useMemo, useRef, useState } from 'react';
import { useLive } from '../live';
import { useParams } from 'react-router-dom';
import {
  Button, Content, Grid, GridItem, Header, HeaderLabel, Icons, InfoCard, Link, LogViewer, Page, Progress, ResponseErrorPanel,
  Segmented, StatusBadge, StructuredMetadataTable, Table, TabbedLayout, Tag,
} from '../ui';
import { useApi } from '@backstage/core-plugin-api';
import { Dialog, DialogContent, DialogTitle, TextField } from '@material-ui/core';
import { AlertRule, BuildRow, ComponentReleases, Pipeline, ProductionRow, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { age, environmentOrder, Note, useAction } from './common';
import { PromotionAction, PromotionFlow } from './PromotionFlow';
import { BuildsTable, IncidentsTable, Severity } from './tables';

type Binding = ComponentReleases['bindings'][number];

/** The release a binding ran before the current one (its history, oldest first), the target of a rollback. */
export function previousRelease(b?: Binding): string | undefined {
  if (!b) return undefined;
  const h = b.history ?? [];
  let i = h.length - 1;
  while (i >= 0 && h[i].release === b.release) i--;
  return i >= 0 ? h[i].release : undefined;
}

/** Ready, Undeploy, or why the binding is not Ready. */
export function bindingState(b?: Binding): string {
  if (!b) return 'NotDeployed';
  if (b.state === 'Undeploy') return 'Undeploy';
  if (b.ready?.status === 'True') return 'Ready';
  return b.ready?.reason ?? 'Progressing';
}

/** One component: build, deploy and observe it, as OpenChoreo's component page does. */
export const ComponentPage = () => {
  const { app = '', name = '' } = useParams();
  const api = useApi(sspApiRef);
  const data = useLive(async () => (await api.listComponents(app)).find(c => c.component.metadata.name === name), [api, app, name]);
  const pipeline = useLive(() => api.pipeline(), [api]);
  const repo = useLive(() => api.repository(app), [api, app]);
  // Production runs on its own hub: its rows join the dev/test bindings on the tabs that list environments.
  const production = useLive(() => api.production(), [api]);
  const prodRows = (production.value?.items ?? []).filter(r => r.application === app && r.component === name);
  const c = data.value;
  const [run, message] = useAction();
  const [busy, setBusy] = useState(false);
  // The header's Deploy is a real action: deploy to the first environment of the pipeline that does
  // not run the component yet (a pull request). Once it runs there, releases move by promotion on
  // the Deploy tab, so the header has nothing to deploy and shows no button.
  const pl = pipeline.value;
  const firstEnvs = pl ? pl.environments.map(e => e.name).filter(e => !pl.paths.some(p => p.targets.includes(e))) : [];
  const target = c ? firstEnvs.find(e => !c.bindings.some(b => b.environment === e)) : undefined;
  const deploy = async () => {
    setBusy(true);
    await run(`Deploy ${name} to ${target}`, () => api.deploy(app, name, target!));
    setBusy(false);
    data.retry();
  };
  return (
    <Page themeId="service">
      <Header
        title={name}
        type="Component"
        crumbs={[{ label: 'Applications', to: '/ssp/applications' }, { label: app, to: `/ssp/applications/${app}` }, { label: name }]}
      >
        {c && <HeaderLabel label="Type" value={c.component.spec.type} />}
        {c && <HeaderLabel label="Latest release" value={<span className="ssp-mono">{c.component.status?.latestRelease ?? 'none'}</span>} />}
        {c && <HeaderLabel label="Source" value={(c.component.spec as any).build ? 'Built from source' : 'Prebuilt image'} />}
        {repo.value?.url && <Button to={repo.value.url} icon={Icons.git}>Repository</Button>}
        {c && target && (
          <Button primary icon={Icons.rocket} onClick={deploy} disabled={busy} title={`Opens a pull request that deploys ${name} to ${target}`}>
            {busy ? 'Deploying…' : `Deploy to ${target}`}
          </Button>
        )}
      </Header>
      {message && <div className="ssp-header-inner" style={{ paddingBottom: 0 }}>{message}</div>}
      {data.loading && !c && <Progress />}
      {data.error && <Content><ResponseErrorPanel error={data.error} /></Content>}
      {!data.loading && !data.error && !c && <Content><ResponseErrorPanel error={new Error(`Component ${name} was not found in app-${app}.`)} /></Content>}
      {c && (
        <TabbedLayout>
          <TabbedLayout.Route path="/" title="Overview">
            <Overview app={app} c={c} pipeline={pipeline.value} repoUrl={repo.value?.url} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/build" title="Build">
            <BuildTab app={app} c={c} reload={data.retry} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/deploy" title="Deploy">
            <DeployTab app={app} c={c} pipeline={pipeline.value} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/releases" title="Releases">
            <ReleasesTab c={c} production={prodRows} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/endpoints" title="Endpoints">
            <EndpointsTab c={c} production={prodRows} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/dependencies" title="Dependencies">
            <DependenciesTab c={c} production={prodRows} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/logs" title="Logs">
            <LogsTab app={app} name={name} c={c} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/metrics" title="Metrics">
            <MetricsTab app={app} name={name} c={c} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/alerts" title="Alerts">
            <AlertsTab app={app} name={name} c={c} repoUrl={repo.value?.url} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/incidents" title="Incidents">
            <ComponentIncidents app={app} c={c} />
          </TabbedLayout.Route>
        </TabbedLayout>
      )}
    </Page>
  );
};

const builds = (app: string, c: ComponentReleases): BuildRow[] =>
  c.builds.map(b => ({ ...b, application: app, component: c.component.metadata.name, revision: b.revision ?? '' }));

const Overview = ({ app, c, pipeline, repoUrl }: { app: string; c: ComponentReleases; pipeline?: Pipeline; repoUrl?: string }) => {
  const spec: any = c.component.spec;
  const envs = environmentOrder(pipeline).filter(e => !pipeline?.environments.find(x => x.name === e)?.production);
  return (
    <Grid>
      <GridItem span={6}>
        <InfoCard title="Component">
          <StructuredMetadataTable
            metadata={{
              Application: <Link to={`/ssp/applications/${app}`}>{app}</Link>,
              Type: spec.type,
              Traits: (spec.traits ?? []).map((t: any) => t.instanceName ?? t.name).join(', ') || 'none',
              Source: spec.build ? `${spec.build.path ?? '.'} (built with ${spec.build.template})` : 'prebuilt image',
              Repository: repoUrl ? <Link to={repoUrl}>{repoUrl}</Link> : '',
              'Latest release': c.component.status?.latestRelease ?? 'none',
            }}
          />
        </InfoCard>
      </GridItem>
      <GridItem span={6}>
        <InfoCard title="Environments" deepLink={{ title: 'Deploy', link: 'deploy' }}>
          <StructuredMetadataTable
            metadata={Object.fromEntries(
              envs.map(e => {
                const b = c.bindings.find(x => x.environment === e);
                return [e, <span key={e} className="ssp-row"><PhaseChip phase={bindingState(b)} /> <span className="ssp-mono">{b?.release ?? ''}</span></span>];
              }),
            )}
          />
        </InfoCard>
      </GridItem>
      <GridItem span={12}>
        <BuildsTable title="Latest builds" items={builds(app, c).slice(0, 5)} />
      </GridItem>
    </Grid>
  );
};

const BuildTab = ({ app, c, reload }: { app: string; c: ComponentReleases; reload: () => void }) => {
  const api = useApi(sspApiRef);
  const [run, message] = useAction();
  const [revision, setRevision] = useState('');
  const [selected, setSelected] = useState<BuildRow>();
  // A running build's log grows: follow it until the build ends.
  const running = !!selected && !['Succeeded', 'Failed', 'Error'].includes(c.builds.find(b => b.name === selected.name)?.phase ?? selected.phase);
  const logs = useLive(async () => (selected ? api.buildLogs(app, selected.name) : undefined), [selected?.name], running ? 3000 : null);
  const name = c.component.metadata.name;
  const canBuild = !!(c.component.spec as any).build;
  return (
    <>
      {message}
      <InfoCard title="Build">
        {canBuild ? (
          <div className="ssp-row" style={{ gap: 16 }}>
            <TextField size="small" variant="outlined" label="Commit (default: latest fetched)" value={revision} onChange={e => setRevision(e.target.value.trim())} style={{ minWidth: 280 }} />
            <Button
              primary
              icon={Icons.build}
              onClick={() => run('Build', async () => { const r = await api.build(app, name, revision || undefined); reload(); return r; })}
            >
              Build now
            </Button>
            <span className="ssp-muted ssp-small">Every push to the repository builds too. A build that changes the image makes a new release.</span>
          </div>
        ) : (
          <span className="ssp-text-2">This component deploys a prebuilt image: it has no spec.build.</span>
        )}
      </InfoCard>
      <BuildsTable title="Builds · select one for its logs" items={builds(app, c)} onSelect={setSelected} />
      <Dialog open={!!selected} onClose={() => setSelected(undefined)} maxWidth="lg" fullWidth>
        <DialogTitle>Build {selected?.name}</DialogTitle>
        <DialogContent>
          {logs.loading && <Progress />}
          {logs.error && <Note>{logs.error.message}</Note>}
          {logs.value && logs.value.length === 0 && <Note>No pods: not started yet, or removed after a successful build.</Note>}
          {logs.value && logs.value.length > 0 && (
            <div style={{ height: 520 }}>
              <LogViewer text={logs.value.map(l => `==> ${l.pod}/${l.container}\n${l.log}`).join('\n')} />
            </div>
          )}
        </DialogContent>
      </Dialog>
    </>
  );
};

const DeployTab = ({ app, c, pipeline }: { app: string; c: ComponentReleases; pipeline?: Pipeline }) => {
  const api = useApi(sspApiRef);
  const [run, message] = useAction();
  const name = c.component.metadata.name;
  const production = useLive(() => api.production(), [api]);
  if (!pipeline) return <Progress />;
  const first = new Set(pipeline.environments.map(e => e.name).filter(e => !pipeline.paths.some(p => p.targets.includes(e))));
  const isProduction = (e: string) => !!pipeline.environments.find(x => x.name === e)?.production;
  const binding = (env: string) => c.bindings.find(x => x.environment === env);
  const productionRow = production.value?.items.find(r => r.application === app && r.component === name);
  const card = (env: string) => (isProduction(env) ? (
    <ProductionCard
      env={env}
      row={productionRow}
      note={production.value?.note}
      onRollback={to => run(`Roll back ${env} to ${to}`, () => api.rollback(app, name, env))}
    />
  ) : (
    <EnvironmentCard
      env={env}
      b={binding(env)}
      first={first.has(env)}
      onDeploy={() => run(`Deploy to ${env}`, () => api.deploy(app, name, env))}
      onState={state => run(`${state === 'Undeploy' ? 'Undeploy' : 'Redeploy'} in ${env}`, () => api.setState(app, name, env, state))}
      onRollback={to => run(`Roll back ${env} to ${to}`, () => api.rollback(app, name, env))}
    />
  ));
  const action = (source: string, target: string, toProduction: boolean): PromotionAction => {
    const from = binding(source);
    const release = from?.release;
    const label = toProduction ? `Export to ${target}` : `Promote to ${target}`;
    if (!from || !release) return { label, note: `nothing runs in ${source}` };
    if (bindingState(from) !== 'Ready') return { label, note: `${release} is not Ready in ${source}` };
    const there = toProduction ? productionRow?.release : binding(target)?.release;
    if (there === release) return { label, note: `${target} runs ${release}`, inSync: true };
    return {
      label,
      note: release,
      onClick: toProduction
        ? () => run(`Export ${release} to ${target}`, () => api.exportRelease(app, name, release, source, target))
        : () => run(`Promote ${release} to ${target}`, () => api.promote(app, name, source, target)),
    };
  };
  return (
    <>
      {message}
      <PromotionFlow pipeline={pipeline} card={card} action={action} height="calc(100vh - 330px)" />
      <p className="ssp-muted ssp-small" style={{ margin: 0, maxWidth: 900 }}>
        Each arrow is a promotion path. Its button opens a pull request: to the application's repository (promote) or to
        releases-pr (export to production, approved by an Operator). A release is promoted when it is Ready in the
        environment the arrow starts from; green arrows are in sync. Deploy and Undeploy on a card are pull requests, too.
      </p>
    </>
  );
};

/** A labelled line in an environment card. */
const Fact = ({ label, children }: { label: string; children: ReactNode }) => (
  <div className="ssp-env-fact">
    <span className="ssp-muted">{label}</span>
    <span>{children}</span>
  </div>
);

const EnvironmentCard = ({ env, b, first, onDeploy, onState, onRollback }: {
  env: string; b?: Binding; first: boolean; onDeploy: () => void; onState: (s: 'Active' | 'Undeploy') => void; onRollback: (to: string) => void;
}) => {
  const state = bindingState(b);
  const prev = b && b.state !== 'Undeploy' && !b.adopted ? previousRelease(b) : undefined;
  const ready = state === 'Ready';
  return (
    <div className="ssp-panel ssp-env">
      <div className="ssp-panel-head">
        <div className="ssp-panel-title">
          <h3>{env}</h3>
          <p>{b ? (b.follows ? 'Follows the latest release' : 'Pinned release') : 'Not deployed'}</p>
        </div>
        <PhaseChip phase={state} />
      </div>
      <div className="ssp-panel-body">
        {b ? (
          <>
            <Fact label="Release"><span className="ssp-mono">{b.release ?? 'none yet'}</span></Fact>
            {b.pendingRelease && <Fact label="Waiting"><span className="ssp-mono">{b.pendingRelease}</span></Fact>}
            {prev && <Fact label="Previous"><span className="ssp-mono ssp-muted">{prev}</span></Fact>}
            {b.traffic?.canaryRelease && <Fact label="Canary">{b.traffic.canaryWeight ?? 0} % to <span className="ssp-mono">{b.traffic.canaryRelease}</span></Fact>}
            {b.line && <Fact label="Line">{b.line}</Fact>}
            {b.adopted && <div style={{ margin: '6px 0' }}><Tag>adopted · read-only</Tag></div>}
            <div className="ssp-env-clusters">
              {b.clusters.map(cl => (
                <div key={cl.name} className="ssp-env-cluster">
                  <Link className="ssp-link" to={`/ssp/clusters/${cl.name}`}>{cl.name}</Link>
                  <PhaseChip phase={cl.state ?? (cl.available ? 'Available' : 'Progressing')} />
                </div>
              ))}
              {b.clusters.length === 0 && <span className="ssp-muted ssp-small">No cluster of the application's sets is in {env}.</span>}
            </div>
            {!ready && b.ready?.message && <p className="ssp-muted ssp-small" style={{ margin: '8px 0 0' }}>{b.ready.message}</p>}
          </>
        ) : (
          <span className="ssp-muted ssp-small">
            {first ? 'Deploy to start: the environment then follows every new release.' : 'Promote a release from the previous environment.'}
          </span>
        )}
      </div>
      {(b || first) && (
        <div className="ssp-panel-foot nodrag nopan ssp-row">
          {!b && first && <Button small primary icon={Icons.rocket} onClick={onDeploy}>Deploy</Button>}
          {prev && <Button small icon={Icons.undo} onClick={() => onRollback(prev)} title={`Opens a pull request that pins ${env} to ${prev}`}>Roll back</Button>}
          {b && b.state !== 'Undeploy' && <Button small onClick={() => onState('Undeploy')}>Undeploy</Button>}
          {b && b.state === 'Undeploy' && <Button small onClick={() => onState('Active')}>Redeploy</Button>}
        </div>
      )}
    </div>
  );
};

const ProductionCard = ({ env, row, note, onRollback }: { env: string; row?: ProductionRow; note?: string; onRollback: (to: string) => void }) => {
  const prev = row && !row.pendingRelease ? row.previousRelease : undefined;
  return (
  <div className="ssp-panel ssp-env">
    <div className="ssp-panel-head">
      <div className="ssp-panel-title">
        <h3>{env} <span className="ssp-kind" style={{ marginLeft: 6 }}>production</span></h3>
        <p>Changes only through releases-pr</p>
      </div>
      <PhaseChip phase={row ? row.state : 'NotDeployed'} />
    </div>
    <div className="ssp-panel-body">
      {row ? (
        <>
          <Fact label="Release"><span className="ssp-mono">{row.release ?? 'none yet'}</span></Fact>
          {row.pendingRelease && <Fact label="Waiting"><span className="ssp-mono">{row.pendingRelease}</span></Fact>}
          {row.rebuiltImage && <Fact label="Rebuilt">{row.reproducible ? 'Same digest as tested' : 'Different digest'}</Fact>}
          {prev && <Fact label="Previous"><span className="ssp-mono ssp-muted">{prev}</span></Fact>}
          <div className="ssp-env-clusters">
            {row.clusters.map(cl => (
              <div key={cl.name} className="ssp-env-cluster">
                <span>{cl.name}</span>
                <PhaseChip phase={cl.state} />
              </div>
            ))}
          </div>
          {row.message && <p className="ssp-muted ssp-small" style={{ margin: '8px 0 0' }}>{row.message}</p>}
        </>
      ) : (
        <span className="ssp-muted ssp-small">{note ?? 'Not in production. Export a release that is Ready in the last environment before it.'}</span>
      )}
    </div>
    {prev && (
      <div className="ssp-panel-foot nodrag nopan ssp-row">
        <Button small icon={Icons.undo} onClick={() => onRollback(prev)} title={`Opens a pull request to releases-pr that an Operator approves`}>Roll back</Button>
      </div>
    )}
  </div>
  );
};

const ReleasesTab = ({ c, production }: { c: ComponentReleases; production: ProductionRow[] }) => {
  const env = (r: ProductionRow) => r.environment ?? 'pr';
  return (
    <Table<ComponentReleases['releases'][number]>
      title={`${c.releases.length} releases`}
      options={{ paging: c.releases.length > 20, pageSize: 20, search: false }}
      columns={[
        { title: 'Release', render: r => (r.latest ? <strong>{r.name} (latest)</strong> : r.name) },
        {
          title: 'Runs in',
          render: r => (
            <>
              {c.bindings.filter(b => b.release === r.name).map(b => <Tag key={b.name}>{b.environment}</Tag>)}
              {production.filter(p => p.release === r.name).map(p => <Tag key={`p-${env(p)}`}>{env(p)} · production</Tag>)}
              {production.filter(p => p.pendingRelease === r.name).map(p => (
                <span key={`w-${env(p)}`} className="ssp-muted ssp-small">waiting in {env(p)}</span>
              ))}
            </>
          ),
        },
        { title: 'Image', render: r => <code style={{ fontSize: 11 }}>{r.image ?? ''}</code> },
        { title: 'Source commit', render: r => <code>{(r.sourceCommit ?? '').substring(0, 12)}</code> },
        { title: 'Age', render: r => age(r.created) },
      ]}
      data={c.releases}
    />
  );
};

const EndpointsTab = ({ c, production }: { c: ComponentReleases; production: ProductionRow[] }) => {
  const rows = [
    ...c.bindings.flatMap(b => (b.endpoints ?? []).map(e => ({ ...e, environment: b.environment }))),
    ...production.flatMap(p => (p.endpoints ?? []).map(e => ({ ...e, environment: `${p.environment ?? 'pr'} (production)` }))),
  ];
  return (
    <Table<(typeof rows)[number]>
      title="Endpoints"
      options={{ paging: false, search: false }}
      emptyContent={<>No endpoints: the Workload declares none, or nothing is deployed yet.</>}
      columns={[
        { title: 'Environment', field: 'environment' },
        { title: 'Endpoint', field: 'name' },
        { title: 'Type', render: e => e.type ?? '' },
        { title: 'Visibility', field: 'visibility' },
        { title: 'Address', render: e => (e.visibility === 'external' ? <Link to={e.url}>{e.url}</Link> : <code>{e.url}</code>) },
      ]}
      data={rows}
    />
  );
};

const DependenciesTab = ({ c, production }: { c: ComponentReleases; production: ProductionRow[] }) => {
  const rows = [
    ...c.bindings.flatMap(b => (b.connections ?? []).map(x => ({ ...x, environment: b.environment }))),
    ...production.flatMap(p => (p.connections ?? []).map(x => ({ ...x, environment: `${p.environment ?? 'pr'} (production)` }))),
  ];
  return (
    <Table<(typeof rows)[number]>
      title="Dependencies (resolved per environment)"
      options={{ paging: false, search: false }}
      emptyContent={<>No dependencies: the Workload declares none (spec.dependencies).</>}
      columns={[
        { title: 'Environment', field: 'environment' },
        { title: 'Calls', render: x => (x.application && x.component ? <Link to={`/ssp/applications/${x.application}/components/${x.component}`}>{x.application}/{x.component}</Link> : x.component ?? '') },
        { title: 'Endpoint', render: x => x.endpoint ?? '' },
        { title: 'State', render: x => <PhaseChip phase={x.state} /> },
        { title: 'Variable', render: x => (x.envName ? <code>{x.envName}</code> : '') },
        { title: 'Address', render: x => (x.url ? <code>{x.url}</code> : x.message ?? '') },
      ]}
      data={rows}
    />
  );
};

const environments = (c: ComponentReleases) => Array.from(new Set(c.bindings.map(b => b.environment)));

/** Environment filter: All plus every environment the component is bound in. */
const EnvironmentSelect = ({ c, value, onChange }: { c: ComponentReleases; value: string; onChange: (v: string) => void }) => (
  <Segmented
    label="Environment"
    value={value || 'all'}
    options={[{ value: 'all', label: 'All environments' }, ...environments(c).map(e => ({ value: e, label: e }))]}
    onChange={v => onChange(v === 'all' ? '' : v)}
  />
);

/** A log line's level, from the usual markers in its text. */
export function levelOf(line: string): 'error' | 'warn' | 'info' | 'debug' | undefined {
  const l = line.slice(0, 200).toLowerCase();
  if (/\b(error|err|fatal|panic|crit|critical|emerg|alert)\b|level=(error|fatal)|"level":"(error|fatal)"/.test(l)) return 'error';
  if (/\b(warn|warning)\b|level=warn|"level":"warn/.test(l)) return 'warn';
  if (/\b(debug|trace)\b|level=(debug|trace)/.test(l)) return 'debug';
  if (/\b(info|notice)\b|level=info/.test(l)) return 'info';
  return undefined;
}

const clock = (iso: string) => {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : `${d.toLocaleTimeString([], { hour12: false })}.${String(d.getMilliseconds()).padStart(3, '0')}`;
};

const LogsTab = ({ app, name, c }: { app: string; name: string; c: ComponentReleases }) => {
  const api = useApi(sspApiRef);
  const [env, setEnv] = useState('');
  const [since, setSince] = useState('1h');
  const [limit, setLimit] = useState(500);
  const [query, setQuery] = useState('');
  const [errorsOnly, setErrorsOnly] = useState(false);
  const [wrap, setWrap] = useState(false);
  // Live by default: new lines arrive every 5 seconds; switch it off to read without the view moving.
  const [live, setLive] = useState(true);
  const logs = useLive(() => api.logs(app, name, { environment: env || undefined, since, limit }), [api, app, name, env, since, limit], live ? 5000 : null);
  const box = useRef<HTMLDivElement>(null);
  // Oldest first, newest at the bottom, as a terminal shows them; the API's order is per stream.
  const lines = useMemo(() => [...(logs.value ?? [])].sort((a, b) => a.time.localeCompare(b.time)), [logs.value]);
  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    return lines.filter(l => (!q || l.line.toLowerCase().includes(q) || l.pod.toLowerCase().includes(q)) && (!errorsOnly || levelOf(l.line) === 'error'));
  }, [lines, query, errorsOnly]);
  // Keep the newest line in view when lines arrive, unless the reader scrolled up.
  const atBottom = useRef(true);
  useEffect(() => {
    const el = box.current;
    if (el && atBottom.current) el.scrollTop = el.scrollHeight;
  }, [shown]);
  const multiEnv = !env && environments(c).length > 1;
  const download = () => {
    const text = shown.map(l => `${l.time} ${l.environment} ${l.cluster} ${l.pod} ${l.line}`).join('\n');
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([text], { type: 'text/plain' }));
    a.download = `${app}-${name}-logs.txt`;
    a.click();
    URL.revokeObjectURL(a.href);
  };
  return (
    <div className="ssp-logs">
      <div className="ssp-logs-bar">
        <EnvironmentSelect c={c} value={env} onChange={setEnv} />
        <Segmented label="Since" value={since} options={['15m', '1h', '6h', '24h', '7d'].map(s => ({ value: s, label: s }))} onChange={setSince} />
        <label className="ssp-search">
          {Icons.search}
          <input className="ssp-input" style={{ width: 190 }} placeholder="Filter lines" value={query} onChange={e => setQuery(e.target.value)} aria-label="Filter lines" />
        </label>
        <span style={{ flex: 1 }} />
        <label className="ssp-switch ssp-switch-sm"><input type="checkbox" checked={errorsOnly} onChange={e => setErrorsOnly(e.target.checked)} /><span className="ssp-switch-track" /><span>Errors only</span></label>
        <label className="ssp-switch ssp-switch-sm"><input type="checkbox" checked={wrap} onChange={e => setWrap(e.target.checked)} /><span className="ssp-switch-track" /><span>Wrap</span></label>
        <label className="ssp-switch ssp-switch-sm"><input type="checkbox" checked={live} onChange={e => setLive(e.target.checked)} /><span className="ssp-switch-track" /><span>Live</span></label>
        <select className="ssp-control ssp-logs-limit" value={limit} onChange={e => setLimit(Number(e.target.value))} aria-label="Lines">
          {[100, 200, 500, 1000, 5000].map(n => <option key={n} value={n}>{n} lines</option>)}
        </select>
        <Button small icon={Icons.refresh} onClick={logs.retry} title="Refresh">Refresh</Button>
        <Button small icon={Icons.download} onClick={download} disabled={!shown.length} title="Download the shown lines" />
      </div>
      <div
        ref={box}
        className={`ssp-logs-view${wrap ? ' is-wrap' : ''}`}
        onScroll={e => {
          const el = e.currentTarget;
          atBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < 24;
        }}
      >
        {logs.error && <div className="ssp-logs-empty">{logs.error.message}</div>}
        {!logs.error && logs.loading && !logs.value && <div className="ssp-logs-empty">Loading…</div>}
        {!logs.error && logs.value && !shown.length && (
          <div className="ssp-logs-empty">{lines.length ? 'No line matches the filter.' : `No log lines in the last ${since}.`}</div>
        )}
        {shown.map((l, i) => {
          const level = levelOf(l.line);
          return (
            <div key={i} className={`ssp-logs-row${level ? ` is-${level}` : ''}`}>
              <span className="ssp-logs-time" title={l.time}>{clock(l.time)}</span>
              {multiEnv && <span className="ssp-logs-env">{l.environment}</span>}
              <span className="ssp-logs-pod" title={`${l.cluster} / ${l.pod}`}>{l.pod.replace(`${name}-`, '')}</span>
              <span className="ssp-logs-msg">{l.line}</span>
            </div>
          );
        })}
      </div>
      <div className="ssp-logs-foot">
        <span>
          {shown.length} of {lines.length} lines{lines.length >= limit ? ` (the newest ${limit})` : ''} · newest at the bottom · {live ? 'refreshing every 5s' : 'times in your time zone'}
        </span>
        <span>From every cluster the component runs on: OpenTelemetry → Loki, through SSP's observer API.</span>
      </div>
    </div>
  );
};

const MetricsTab = ({ app, name, c }: { app: string; name: string; c: ComponentReleases }) => {
  const api = useApi(sspApiRef);
  const [env, setEnv] = useState('');
  const metrics = useLive(() => api.metrics(app, name, env || undefined), [api, app, name, env]);
  const rows = metrics.value ?? [];
  const maxMem = Math.max(1, ...rows.map(r => r.memoryBytes ?? 0));
  const maxCpu = Math.max(0.001, ...rows.map(r => r.cpu ?? 0));
  const bar = (v: number, max: number, color: string) => (
    <div style={{ background: 'var(--ssp-hover)', width: 160, height: 6, borderRadius: 3 }}>
      <div style={{ background: color, width: `${Math.round((v / max) * 100)}%`, height: 6, borderRadius: 3 }} />
    </div>
  );
  return (
    <InfoCard title="Metrics" subheader="CPU Usage and Memory Usage per cluster, now (OpenTelemetry → Prometheus).">
      <div className="ssp-row" style={{ gap: 12, marginBottom: 16 }}>
        <EnvironmentSelect c={c} value={env} onChange={setEnv} />
        <Button icon={Icons.refresh} onClick={metrics.retry}>Refresh</Button>
      </div>
      {metrics.error && <Note>{metrics.error.message}</Note>}
      <Table<(typeof rows)[number]>
        isLoading={metrics.loading}
        options={{ paging: false, search: false, toolbar: false }}
        emptyContent={<>No samples yet.</>}
        columns={[
          { title: 'Cluster', render: r => <Link to={`/ssp/clusters/${r.cluster}`}>{r.cluster}</Link> },
          { title: 'CPU Usage', render: r => (r.cpu == null ? '' : <span className="ssp-row">{bar(r.cpu, maxCpu, 'var(--ssp-accent)')}{(r.cpu * 1000).toFixed(1)} m</span>) },
          { title: 'Memory Usage', render: r => (r.memoryBytes == null ? '' : <span className="ssp-row">{bar(r.memoryBytes, maxMem, '#7a5af8')}{(r.memoryBytes / 1048576).toFixed(0)} MiB</span>) },
        ]}
        data={rows}
      />
    </InfoCard>
  );
};

const ALERT_STATE: Record<string, { label: string; tone: 'error' | 'warn' | 'ok' }> = {
  firing: { label: 'Firing', tone: 'error' },
  pending: { label: 'Pending', tone: 'warn' },
  inactive: { label: 'OK', tone: 'ok' },
};

const duration = (s?: number | null) => (!s ? 'at once' : s % 3600 === 0 ? `${s / 3600}h` : s % 60 === 0 ? `${s / 60}m` : `${s}s`);

/** A number from Prometheus, short: 1.04e+08 → 104M. */
const shortValue = (v?: string | null) => {
  const n = Number(v);
  if (v == null || Number.isNaN(n)) return v ?? '';
  const units: [number, string][] = [[1e9, 'G'], [1e6, 'M'], [1e3, 'k']];
  for (const [d, u] of units) if (Math.abs(n) >= d) return `${(n / d).toFixed(n / d >= 100 ? 0 : 1)}${u}`;
  return String(Math.round(n * 1000) / 1000);
};

/**
 * The component's alert rules (its alert-rules trait) as the stack's Prometheus evaluates them, per
 * environment: firing, pending (the condition holds, not yet for long enough) or OK.
 */
const AlertsTab = ({ app, name, c, repoUrl }: { app: string; name: string; c: ComponentReleases; repoUrl?: string }) => {
  const api = useApi(sspApiRef);
  const [env, setEnv] = useState('');
  const alerts = useLive(() => api.alerts(app, name, env || undefined), [api, app, name, env]);
  const rows = [...(alerts.value ?? [])].sort(
    (a, b) => ['firing', 'pending', 'inactive'].indexOf(a.state) - ['firing', 'pending', 'inactive'].indexOf(b.state) || a.name.localeCompare(b.name) || a.environment.localeCompare(b.environment),
  );
  const hasTrait = ((c.component.spec as any).traits ?? []).some((t: any) => t.name === 'alert-rules');
  const file = repoUrl ? `${repoUrl.replace(/\.git$/, '')}/src/branch/main/deploy/components/${name}.yaml` : undefined;
  const firing = rows.filter(r => r.state === 'firing').length;
  return (
    <>
      <div className="ssp-row" style={{ gap: 12, marginBottom: 16 }}>
        <EnvironmentSelect c={c} value={env} onChange={setEnv} />
        <span style={{ flex: 1 }} />
        <span className="ssp-muted ssp-small">
          {rows.length ? `${rows.length} rule${rows.length === 1 ? '' : 's'} · ${firing} firing · refreshes by itself` : ''}
        </span>
        <Button small icon={Icons.refresh} onClick={alerts.retry}>Refresh</Button>
        {file && <Button small to={file} icon={Icons.git}>Edit rules</Button>}
      </div>
      {alerts.error && <ResponseErrorPanel error={alerts.error} />}
      <Table<AlertRule>
        title="Alert rules"
        isLoading={alerts.loading && !alerts.value}
        options={{ paging: false, search: false }}
        emptyContent={
          hasTrait ? (
            <>No rule is loaded yet: rules reach the stack's Prometheus within a minute of a release running in an environment.</>
          ) : (
            <>
              No alert rules. Add the <code>alert-rules</code> trait to the component ({file ? <Link to={file}>deploy/components/{name}.yaml</Link> : `deploy/components/${name}.yaml`});
              the rules travel with the release, and environments with incidents on open one when a rule fires.
            </>
          )
        }
        columns={[
          {
            title: 'State',
            width: '110px',
            render: r => {
              const s = r.health === 'err' ? { label: 'Error', tone: 'error' as const } : ALERT_STATE[r.state] ?? { label: r.state, tone: 'ok' as const };
              return <StatusBadge tone={s.tone} label={s.label} />;
            },
          },
          { title: 'Alert', render: r => <strong>{r.name}</strong> },
          { title: 'Environment', field: 'environment', width: '110px' },
          { title: 'Severity', width: '110px', render: r => <Severity severity={r.severity ?? undefined} /> },
          {
            title: 'Condition',
            render: r => (
              <div>
                <code className="ssp-alert-expr">{r.expr}</code>
                <div className="ssp-muted ssp-small">for {duration(r.forSeconds)}</div>
              </div>
            ),
          },
          { title: 'Summary', render: r => r.lastError ? <span className="ssp-err-text">{r.lastError}</span> : r.summary ?? '' },
          {
            title: 'Since',
            width: '120px',
            render: r =>
              r.state === 'inactive' || !r.activeAt ? (
                <span className="ssp-muted">—</span>
              ) : (
                <span title={`${r.activeAt} · value ${r.value ?? ''}`}>
                  {age(r.activeAt)}
                  {r.value && <div className="ssp-muted ssp-small">value {shortValue(r.value)}</div>}
                </span>
              ),
          },
        ]}
        data={rows}
      />
      <p className="ssp-muted ssp-small" style={{ margin: '12px 0 0', maxWidth: 900 }}>
        Rules come from the component's <code>alert-rules</code> trait and travel with its releases; the stack's Prometheus
        evaluates them in every environment the component runs in. A rule is Pending while its condition holds but not yet
        for its duration. In environments with incidents on, a firing rule opens an incident (Incidents tab) and the SRE
        channel is told.
      </p>
    </>
  );
};

const ComponentIncidents = ({ app, c }: { app: string; c: ComponentReleases }) => {
  const api = useApi(sspApiRef);
  const names = new Set(c.bindings.map(b => b.name));
  const incidents = useLive(async () => (await api.incidents(app)).filter(i => names.has(i.binding)), [api, app]);
  return (
    <>
      {incidents.error && <ResponseErrorPanel error={incidents.error} />}
      <IncidentsTable items={incidents.value ?? []} loading={incidents.loading} showApplication={false} />
    </>
  );
};
