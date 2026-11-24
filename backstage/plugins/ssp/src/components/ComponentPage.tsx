import { ReactNode, useMemo, useState } from 'react';
import { useLive } from '../live';
import { useParams } from 'react-router-dom';
import {
  Button, Content, Grid, GridItem, Header, HeaderLabel, Icons, InfoCard, Link, Page, Progress, ResponseErrorPanel, StructuredMetadataTable, Table, TabbedLayout, Tag,
} from '../ui';
import { useApi } from '@backstage/core-plugin-api';
import { ComponentReleases, Pipeline, sspApiRef } from '../api';
import { Slot, SlotContext, useModules, useSlotTabs } from '../modules';
import { PhaseChip } from './PhaseChip';
import { age, environmentOrder, useAction } from './common';
import { PromotionAction, PromotionFlow } from './PromotionFlow';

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
  const c = data.value;
  // What module views of this component see (ADR-014 slots).
  const ctx: SlotContext = useMemo(
    () => ({
      application: app,
      component: name,
      environments: c ? Array.from(new Set(c.bindings.map(b => b.environment))) : [],
      extensions: (c?.component.spec as any)?.extensions ?? {},
      spec: c?.component.spec,
      status: c?.component.status,
    }),
    [app, name, c],
  );
  const moduleTabs = useSlotTabs('component.tab', ctx);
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
        {c && <HeaderLabel label="Source" value={(c.component.spec as any).extensions?.build ? 'Built from source' : 'Prebuilt image'} />}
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
            <Overview app={app} c={c} pipeline={pipeline.value} repoUrl={repo.value?.url} ctx={ctx} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/deploy" title="Deploy">
            <DeployTab app={app} c={c} pipeline={pipeline.value} ctx={ctx} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/releases" title="Releases">
            <ReleasesTab c={c} />
          </TabbedLayout.Route>
          {/* Build, Endpoints, Dependencies, Logs, Metrics, Alerts, Incidents... come from modules. */}
          {moduleTabs.map(t => (
            <TabbedLayout.Route key={t.key} path={t.path} title={t.title}>
              {t.node}
            </TabbedLayout.Route>
          ))}
        </TabbedLayout>
      )}
    </Page>
  );
};

const Overview = ({ app, c, pipeline, repoUrl, ctx }: { app: string; c: ComponentReleases; pipeline?: Pipeline; repoUrl?: string; ctx: SlotContext }) => {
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
              Source: spec.extensions?.build ? `${spec.extensions.build.path ?? '.'} (built with ${spec.extensions.build.template})` : 'prebuilt image',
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
      {/* Latest build, production, identity...: cards of enabled modules. */}
      <Slot name="component.overview.card" ctx={ctx} wrap="grid" />
    </Grid>
  );
};

const DeployTab = ({ app, c, pipeline, ctx }: { app: string; c: ComponentReleases; pipeline?: Pipeline; ctx: SlotContext }) => {
  const api = useApi(sspApiRef);
  const [run, message] = useAction();
  const name = c.component.metadata.name;
  const modules = useModules();
  const productionModule = modules.enabled('production-stack');
  if (!pipeline) return <Progress />;
  const first = new Set(pipeline.environments.map(e => e.name).filter(e => !pipeline.paths.some(p => p.targets.includes(e))));
  const isProduction = (e: string) => !!pipeline.environments.find(x => x.name === e)?.production;
  const binding = (env: string) => c.bindings.find(x => x.environment === env);
  const card = (env: string) => (isProduction(env) ? (
    <ProductionCard env={env} ctx={{ ...ctx, environment: env }} enabled={productionModule} />
  ) : (
    <EnvironmentCard
      env={env}
      b={binding(env)}
      first={first.has(env)}
      ctx={{ ...ctx, environment: env }}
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
    if (toProduction && !productionModule) return { label, note: 'the production-stack module is not enabled' };
    const there = toProduction ? undefined : binding(target)?.release;
    if (there === release) return { label, note: `${target} runs ${release}`, inSync: true };
    return {
      label,
      note: release,
      onClick: toProduction
        ? () =>
            run(`Export ${release} to ${target}`, () =>
              api.moduleCall('production-stack', 'POST', `/applications/${app}/components/${name}/export`, { release, from: source }),
            )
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

const EnvironmentCard = ({ env, b, first, ctx, onDeploy, onState, onRollback }: {
  env: string; b?: Binding; first: boolean; ctx: SlotContext; onDeploy: () => void; onState: (s: 'Active' | 'Undeploy') => void; onRollback: (to: string) => void;
}) => {
  // Module facts and actions on the card see the binding with its module sections.
  const cardCtx: SlotContext = { ...ctx, binding: b ? { spec: { extensions: b.specExtensions ?? {} }, status: { extensions: b.statusExtensions ?? {} } } : undefined };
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
            {b.line && <Fact label="Line">{b.line}</Fact>}
            <Slot name="environment.card.fact" ctx={cardCtx} />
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
          <Slot name="environment.card.action" ctx={cardCtx} />
        </div>
      )}
    </div>
  );
};

/**
 * Production runs on its own hub and is the production-stack module's (ADR-009, ADR-010): its card
 * shows the module's views for the environment, or says that the module is not enabled.
 */
const ProductionCard = ({ env, ctx, enabled }: { env: string; ctx: SlotContext; enabled: boolean }) => (
  <div className="ssp-panel ssp-env">
    <div className="ssp-panel-head">
      <div className="ssp-panel-title">
        <h3>{env} <span className="ssp-kind" style={{ marginLeft: 6 }}>production</span></h3>
        <p>Changes only through the releases repository</p>
      </div>
    </div>
    <div className="ssp-panel-body nodrag nopan">
      {enabled ? (
        <Slot name="environment.card.fact" ctx={{ ...ctx, production: true }} />
      ) : (
        <span className="ssp-muted ssp-small">Production is shown by the production-stack module, which is not enabled on this hub.</span>
      )}
    </div>
  </div>
);

const ReleasesTab = ({ c }: { c: ComponentReleases }) => {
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
