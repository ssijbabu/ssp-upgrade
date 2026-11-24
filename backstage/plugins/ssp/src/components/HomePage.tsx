import { Content, Header, Link, Page, Section, Stats, Table } from '../ui';
import { useLive } from '../live';
import { useApi } from '@backstage/core-plugin-api';
import { KubernetesCluster, PullRequestRow, sspApiRef } from '../api';
import { PERSONAS, usePersona } from '../persona';
import { PhaseChip } from './PhaseChip';
import { age, Note, StatCard } from './common';
import { BindingsTable, BuildsTable, IncidentsTable } from './tables';
import { TemplateCards } from './CreatePage';

const DAY = 24 * 3600 * 1000;
const recent = (ts?: string) => !!ts && Date.now() - Date.parse(ts) < DAY;

/** The home page of the current persona. */
export const HomePage = () => {
  const persona = usePersona();
  return (
    <Page themeId="home">
      <Header title={`${greeting()}`} subtitle={PERSONAS[persona].description} type={`${PERSONAS[persona].title} view`} />
      <Content>
        {persona === 'developer' && <DeveloperHome />}
        {persona === 'platform-engineer' && <PlatformEngineerHome />}
        {persona === 'operator' && <OperatorHome />}
        {persona === 'sre' && <SreHome />}
      </Content>
    </Page>
  );
};

const greeting = () => {
  const h = new Date().getHours();
  return h < 12 ? 'Good morning' : h < 18 ? 'Good afternoon' : 'Good evening';
};

const DeveloperHome = () => {
  const api = useApi(sspApiRef);
  const apps = useLive(() => api.listApplications(), [api]);
  const bindings = useLive(() => api.bindings(), [api]);
  const builds = useLive(() => api.builds(10), [api]);
  const incidents = useLive(() => api.incidents(), [api]);
  const unhealthy = (bindings.value ?? []).filter(b => b.state !== 'Ready');
  const failed = (builds.value ?? []).filter(b => b.phase === 'Failed');
  return (
    <>
      <Stats>
        <StatCard value={apps.value?.length ?? '…'} label="Applications" to="/ssp/applications" />
        <StatCard value={bindings.value ? bindings.value.length - unhealthy.length : '…'} label="Deployments Ready" />
        <StatCard value={bindings.value ? unhealthy.length : '…'} label="Deployments not Ready" tone={unhealthy.length ? 'warn' : 'ok'} />
        <StatCard value={builds.value ? failed.length : '…'} label="Failed builds (latest 10)" to="/ssp/builds" tone={failed.length ? 'error' : 'ok'} />
      </Stats>
      <Section title="Start something new">
        <TemplateCards group="application" />
      </Section>
      {unhealthy.length > 0 && <BindingsTable title="Needs attention: deployments that are not Ready" items={unhealthy} />}
      <BuildsTable items={builds.value ?? []} loading={builds.loading} title="Recent builds" />
      <IncidentsTable title="Incidents in the last day" items={(incidents.value ?? []).filter(i => recent(i.lastSeen))} loading={incidents.loading} />
    </>
  );
};

const PlatformEngineerHome = () => {
  const api = useApi(sspApiRef);
  const clusters = useLive(() => api.listClusters(), [api]);
  const addOns = useLive(() => api.addOns(), [api]);
  const prs = useLive(() => api.pullRequests(['fleet-np', 'platform']), [api]);
  const apps = useLive(() => api.listApplications(), [api]);
  const notReady = (clusters.value ?? []).filter(c => c.status?.phase !== 'Ready');
  const brokenAddOns = (addOns.value ?? []).filter(a => !a.available || a.degraded);
  return (
    <>
      <Stats>
        <StatCard value={clusters.value ? `${clusters.value.length - notReady.length}/${clusters.value.length}` : '…'} label="Clusters Ready" to="/ssp/clusters" tone={notReady.length ? 'warn' : 'ok'} />
        <StatCard value={addOns.value ? brokenAddOns.length : '…'} label="Add-ons not available" to="/ssp/health" tone={brokenAddOns.length ? 'error' : 'ok'} />
        <StatCard value={prs.value ? prs.value.items.length : '…'} label="Pull requests to review" to="/ssp/requests" tone={prs.value?.items.length ? 'warn' : 'ok'} />
        <StatCard value={apps.value?.length ?? '…'} label="Applications" to="/ssp/applications" />
      </Stats>
      <Section title="Waiting for your review">
        <Note>{prs.value?.note}</Note>
        <PullRequestsTable items={prs.value?.items ?? []} loading={prs.loading} />
      </Section>
      {notReady.length > 0 && (
        <Section title="Clusters not Ready">
          <Table<KubernetesCluster>
            options={{ paging: false, search: false, toolbar: false }}
            columns={[
              { title: 'Cluster', render: c => <Link to={`/ssp/clusters/${c.metadata.name}`}>{c.metadata.name}</Link> },
              { title: 'Phase', render: c => <PhaseChip phase={c.status?.phase} /> },
              { title: 'Detail', render: c => c.status?.message ?? '' },
            ]}
            data={notReady}
          />
        </Section>
      )}
      <Section title="Publish to teams">
        <TemplateCards group="platform" />
      </Section>
    </>
  );
};

const OperatorHome = () => {
  const api = useApi(sspApiRef);
  const production = useLive(() => api.production(), [api]);
  const rows = production.value?.items ?? [];
  const waiting = rows.filter(r => r.pendingRelease);
  const failing = rows.filter(r => r.state !== 'Ready' && !r.pendingRelease);
  return (
    <>
      <Stats>
        <StatCard value={production.value ? production.value.pullRequests.length : '…'} label="Releases waiting for approval" to="/ssp/production" tone={production.value?.pullRequests.length ? 'warn' : 'ok'} />
        <StatCard value={production.value ? rows.length - waiting.length - failing.length : '…'} label="Running Ready in production" to="/ssp/production" />
        <StatCard value={production.value ? waiting.length : '…'} label="Merged, waiting (change window, rebuild)" to="/ssp/production" />
        <StatCard value={production.value ? failing.length : '…'} label="Not Ready in production" to="/ssp/production" tone={failing.length ? 'error' : 'ok'} />
      </Stats>
      <Note>{production.value?.note}</Note>
      <Section title="Releases waiting for an Operator">
        <Table<{ number: number; title: string; url: string; user: string }>
          isLoading={production.loading}
          options={{ paging: false, search: false, toolbar: false }}
          emptyContent="Nothing to approve."
          columns={[
            { title: 'Pull request', render: p => <Link to={p.url}>#{p.number} {p.title}</Link> },
            { title: 'Exported by', field: 'user' },
            { title: '', render: p => <Link to={p.url}>Review the evidence and approve in releases-pr</Link> },
          ]}
          data={production.value?.pullRequests ?? []}
        />
      </Section>
      {(waiting.length > 0 || failing.length > 0) && (
        <Section title="Production that needs a look">
          <BindingsTable title="Not Ready or waiting" items={[...waiting, ...failing].map(r => ({ ...r, environment: 'pr', binding: r.component }))} />
        </Section>
      )}
    </>
  );
};

const SreHome = () => {
  const api = useApi(sspApiRef);
  const incidents = useLive(() => api.incidents(), [api]);
  const bindings = useLive(() => api.bindings(), [api]);
  const production = useLive(() => api.production(), [api]);
  const clusters = useLive(() => api.listClusters(), [api]);
  const open = (incidents.value ?? []).filter(i => recent(i.lastSeen));
  const unhealthy = (bindings.value ?? []).filter(b => b.state !== 'Ready');
  const prodUnhealthy = (production.value?.items ?? []).filter(r => r.state !== 'Ready');
  const notReady = (clusters.value ?? []).filter(c => c.status?.phase !== 'Ready');
  return (
    <>
      <Stats>
        <StatCard value={incidents.value ? open.length : '…'} label="Incidents in the last day" to="/ssp/incidents" tone={open.length ? 'error' : 'ok'} />
        <StatCard value={production.value ? prodUnhealthy.length : '…'} label="Not Ready in production" to="/ssp/production" tone={prodUnhealthy.length ? 'error' : 'ok'} />
        <StatCard value={bindings.value ? unhealthy.length : '…'} label="Not Ready in dv/te" to="/ssp/health" tone={unhealthy.length ? 'warn' : 'ok'} />
        <StatCard value={clusters.value ? notReady.length : '…'} label="Clusters not Ready" to="/ssp/clusters" tone={notReady.length ? 'warn' : 'ok'} />
      </Stats>
      <IncidentsTable title="Latest incidents" items={(incidents.value ?? []).slice(0, 10)} loading={incidents.loading} />
      {unhealthy.length > 0 && <BindingsTable title="Unhealthy deployments" items={unhealthy} />}
    </>
  );
};

export const PullRequestsTable = ({ items, loading }: { items: (PullRequestRow & { repo: string })[]; loading?: boolean }) => (
  <Table<PullRequestRow & { repo: string }>
    isLoading={loading}
    options={{ paging: false, search: false, toolbar: false }}
    emptyContent="No open pull requests."
    columns={[
      { title: 'Repository', field: 'repo' },
      { title: 'Pull request', render: p => <Link to={p.url}>#{p.number} {p.title}</Link> },
      { title: 'By', field: 'user' },
      { title: 'Files', render: p => <span className="ssp-mono">{p.files.join(', ')}</span> },
      { title: 'Opened', render: p => `${age(p.createdAt)} ago` },
    ]}
    data={items}
  />
);
