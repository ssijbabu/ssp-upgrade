import { Content, Grid, Header, Link, Page, Section, Stats, Table } from '../ui';
import { useLive } from '../live';
import { useApi } from '@backstage/core-plugin-api';
import { PullRequestRow, sspApiRef } from '../api';
import { Slot, useModules } from '../modules';
import { PERSONAS, usePersona } from '../persona';
import { age, Note, StatCard } from './common';
import { BindingsTable } from './tables';
import { TemplateCards } from './CreatePage';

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

/** Cards of enabled modules for this persona (home.card@v1): builds, incidents, clusters, production. */
const ModuleCards = ({ persona }: { persona: string }) => (
  <Grid>
    <Slot name="home.card" ctx={{ persona }} wrap="grid" />
  </Grid>
);

const DeveloperHome = () => {
  const api = useApi(sspApiRef);
  const apps = useLive(() => api.listApplications(), [api]);
  const bindings = useLive(() => api.bindings(), [api]);
  const unhealthy = (bindings.value ?? []).filter(b => b.state !== 'Ready');
  return (
    <>
      <Stats>
        <StatCard value={apps.value?.length ?? '…'} label="Applications" to="/ssp/applications" />
        <StatCard value={bindings.value ? bindings.value.length - unhealthy.length : '…'} label="Deployments Ready" />
        <StatCard value={bindings.value ? unhealthy.length : '…'} label="Deployments not Ready" tone={unhealthy.length ? 'warn' : 'ok'} />
      </Stats>
      <Section title="Start something new">
        <TemplateCards group="application" />
      </Section>
      {unhealthy.length > 0 && <BindingsTable title="Needs attention: deployments that are not Ready" items={unhealthy} />}
      <ModuleCards persona="developer" />
    </>
  );
};

const PlatformEngineerHome = () => {
  const api = useApi(sspApiRef);
  const prs = useLive(() => api.pullRequests(['fleet-np', 'platform']), [api]);
  const apps = useLive(() => api.listApplications(), [api]);
  const modules = useModules();
  const notReady = modules.items.filter(m => m.phase !== 'Ready');
  return (
    <>
      <Stats>
        <StatCard value={modules.items.length} label="Modules enabled" to="/ssp/platform" tone={notReady.length ? 'warn' : 'ok'} />
        <StatCard value={prs.value ? prs.value.items.length : '…'} label="Pull requests to review" to="/ssp/requests" tone={prs.value?.items.length ? 'warn' : 'ok'} />
        <StatCard value={apps.value?.length ?? '…'} label="Applications" to="/ssp/applications" />
      </Stats>
      <Section title="Waiting for your review">
        <Note>{prs.value?.note}</Note>
        <PullRequestsTable items={prs.value?.items ?? []} loading={prs.loading} />
      </Section>
      <ModuleCards persona="platform-engineer" />
      <Section title="Publish to teams">
        <TemplateCards group="platform" />
      </Section>
    </>
  );
};

const OperatorHome = () => <ModuleCards persona="operator" />;

const SreHome = () => {
  const api = useApi(sspApiRef);
  const bindings = useLive(() => api.bindings(), [api]);
  const unhealthy = (bindings.value ?? []).filter(b => b.state !== 'Ready');
  return (
    <>
      <Stats>
        <StatCard value={bindings.value ? unhealthy.length : '…'} label="Not Ready in dv/te" tone={unhealthy.length ? 'warn' : 'ok'} />
      </Stats>
      <ModuleCards persona="sre" />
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
