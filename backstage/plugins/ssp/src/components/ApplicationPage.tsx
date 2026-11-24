import { useParams } from 'react-router-dom';
import { useLive } from '../live';
import {
  Button, Content, Grid, GridItem, Header, HeaderLabel, Icons, InfoCard, Link, Page, Progress, ResponseErrorPanel, StructuredMetadataTable,
  Table, TabbedLayout,
} from '../ui';
import { configApiRef, useApi } from '@backstage/core-plugin-api';
import { ComponentReleases, Condition, ManagedResource, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { appStage } from './ApplicationsPage';
import { bindingState } from './ComponentPage';
import { CellDiagram } from './CellDiagram';
import { age, environmentOrder } from './common';
import { BuildsTable, IncidentsTable } from './tables';

/** The scaffolder form of a template, with fields filled in. */
export function templateLink(template: string, formData?: Record<string, unknown>): string {
  const q = formData ? `?formData=${encodeURIComponent(JSON.stringify(formData))}` : '';
  return `/ssp/create/default/${template}${q}`;
}

/** One application (OpenChoreo's project): its components, where they run, builds and resources. */
export const ApplicationPage = () => {
  const { name = '' } = useParams();
  const api = useApi(sspApiRef);
  const fleetRepo = useApi(configApiRef).getOptionalString('ssp.fleetRepoUrl');
  const { value: a, loading, error } = useLive(() => api.getApplication(name), [api, name]);
  const components = useLive(() => api.listComponents(name), [api, name]);
  const pipeline = useLive(() => api.pipeline(), [api]);
  const repo = useLive(() => api.repository(name), [api, name]);
  const envs = environmentOrder(pipeline.value).filter(e => !pipeline.value?.environments.find(x => x.name === e)?.production);
  const items = components.value ?? [];
  return (
    <Page themeId="app">
      <Header title={name} type="Application" crumbs={[{ label: 'Applications', to: '/ssp/applications' }, { label: name }]}>
        {a && <HeaderLabel label="Status" value={<PhaseChip phase={appStage(a)} />} />}
        {a && <HeaderLabel label="Team" value={a.spec.owner.team} />}
        {a && <HeaderLabel label="Type" value={a.spec.type} />}
        {a && <HeaderLabel label="Components" value={components.value ? components.value.length : '…'} />}
        {repo.value?.url && <Button to={repo.value.url} icon={Icons.git}>Repository</Button>}
        {a && (
          <Button primary icon={Icons.plus} to={templateLink('ssp-create-component', { application: `system:default/${name}` })}>
            Create component
          </Button>
        )}
      </Header>
      {loading && <Progress />}
      {error && <Content><ResponseErrorPanel error={error} /></Content>}
      {a && (
        <TabbedLayout>
          <TabbedLayout.Route path="/" title="Overview">
            <Grid>
              <GridItem span={6}>
                <InfoCard title="Application">
                  <StructuredMetadataTable
                    metadata={{
                      Team: a.spec.owner.team,
                      'Owner groups': (a.spec.owner.groups ?? []).join(', ') || 'none',
                      'Application type': a.spec.type,
                      'Cluster sets': (a.spec.clusterSets ?? []).join(', ') || 'none',
                      Repository: repo.value?.url ? <Link to={repo.value.url}>{repo.value.url}</Link> : 'none',
                      'Onboarded by': fleetRepo ? (
                        <Link to={`${fleetRepo}/src/branch/main/applications/${a.metadata.name}.yaml`}>fleet-np: applications/{a.metadata.name}.yaml</Link>
                      ) : `applications/${a.metadata.name}.yaml`,
                    }}
                  />
                </InfoCard>
              </GridItem>
              <GridItem span={6}>
                <InfoCard title="Status">
                  <StructuredMetadataTable
                    metadata={{
                      Status: <PhaseChip phase={appStage(a)} />,
                      'Hub namespace': a.status?.namespace ?? '',
                      'Bound cluster sets': (a.status?.boundClusterSets ?? []).join(', '),
                      Clusters: (a.status?.clusters ?? []).map(c => (
                        <div key={c}><Link to={`/ssp/clusters/${c}`}>{c}</Link></div>
                      )),
                    }}
                  />
                </InfoCard>
              </GridItem>
              <GridItem span={12}>
                <Table<ComponentReleases>
                  title="Components"
                  isLoading={components.loading}
                  emptyContent={<>No components yet. Create one: it opens a pull request to the application's repository.</>}
                  options={{ paging: false, search: false }}
                  columns={[
                    { title: 'Component', render: c => <Link to={`/ssp/applications/${name}/components/${c.component.metadata.name}`}>{c.component.metadata.name}</Link> },
                    { title: 'Type', render: c => c.component.spec.type },
                    { title: 'Latest release', render: c => c.component.status?.latestRelease ?? '' },
                    ...envs.map(e => ({
                      title: e,
                      render: (c: ComponentReleases) => <PhaseChip phase={bindingState(c.bindings.find(b => b.environment === e))} />,
                    })),
                    { title: 'Last build', render: c => (c.builds[0] ? <PhaseChip phase={c.builds[0].phase === 'Succeeded' ? 'Ready' : c.builds[0].phase} /> : '') },
                  ]}
                  data={items}
                />
              </GridItem>
              <GridItem span={12}>
                <Table<Condition>
                  title="Conditions"
                  options={{ paging: false, search: false }}
                  columns={[
                    { title: 'Type', field: 'type', render: c => <strong>{c.type}</strong> },
                    { title: 'Status', field: 'status', render: c => <PhaseChip phase={c.status} /> },
                    { title: 'Reason', field: 'reason' },
                    { title: 'Message', field: 'message' },
                    { title: 'Since', field: 'lastTransitionTime', render: c => <span title={c.lastTransitionTime}>{age(c.lastTransitionTime)} ago</span> },
                  ]}
                  data={a.status?.conditions ?? []}
                />
              </GridItem>
            </Grid>
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/cell" title="Cell diagram">
            {components.loading ? <Progress /> : <CellDiagram application={name} items={items} environments={envs} />}
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/deploy" title="Deploy">
            <Table<ComponentReleases>
              title="Where each component runs (open a component to deploy, promote or export it)"
              isLoading={components.loading || pipeline.loading}
              options={{ paging: false, search: false }}
              columns={[
                { title: 'Component', render: c => <Link to={`/ssp/applications/${name}/components/${c.component.metadata.name}/deploy`}>{c.component.metadata.name}</Link> },
                ...envs.map(e => ({
                  title: e,
                  render: (c: ComponentReleases) => {
                    const b = c.bindings.find(x => x.environment === e);
                    return (
                      <div>
                        <PhaseChip phase={bindingState(b)} />
                        <div style={{ fontSize: 12 }}>{b?.release ?? ''}</div>
                      </div>
                    );
                  },
                })),
              ]}
              data={items}
            />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/builds" title="Builds">
            <BuildsTable
              loading={components.loading}
              items={items
                .flatMap(c => c.builds.map(b => ({ ...b, application: name, component: c.component.metadata.name, revision: b.revision ?? '' })))
                .sort((x, y) => String(y.started).localeCompare(String(x.started)))}
            />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/resources" title="Resources">
            <ResourcesTab name={name} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/dependencies" title="Dependencies">
            <DependenciesTab name={name} items={items} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/incidents" title="Incidents">
            <AppIncidents name={name} />
          </TabbedLayout.Route>
        </TabbedLayout>
      )}
    </Page>
  );
};

const ResourcesTab = ({ name }: { name: string }) => {
  const api = useApi(sspApiRef);
  const r = useLive(() => api.resources(name), [api, name]);
  return (
    <>
      {r.error && <ResponseErrorPanel error={r.error} />}
      <Table<ManagedResource>
        title="Managed resources"
        actions={
          <Button small primary icon={Icons.plus} to={templateLink('ssp-create-resource', { application: `system:default/${name}` })}>
            Create resource
          </Button>
        }
        isLoading={r.loading}
        options={{ paging: false, search: false }}
        emptyContent={<>No resources. Components use them through spec.uses on their Workload.</>}
        columns={[
          { title: 'Resource', field: 'name' },
          { title: 'Type', field: 'type' },
          { title: 'Environment', field: 'environment' },
          { title: 'Status', render: x => <PhaseChip phase={x.ready ? 'Ready' : 'Progressing'} /> },
          { title: 'Outputs', render: x => Object.entries(x.outputs).map(([k, v]) => <div key={k}><code>{k}</code>: {v}</div>) },
          { title: 'Clusters', render: x => x.clusters.map(c => `${c.name}: ${c.state ?? '?'}`).join(', ') },
          { title: 'Detail', render: x => (x.ready ? '' : x.message) },
        ]}
        data={r.value ?? []}
      />
    </>
  );
};

const DependenciesTab = ({ name, items }: { name: string; items: ComponentReleases[] }) => {
  const rows = items.flatMap(c => c.bindings.flatMap(b => (b.connections ?? []).map(x => ({ ...x, from: c.component.metadata.name, environment: b.environment }))));
  return (
    <Table<(typeof rows)[number]>
      title="Calls between components (resolved per environment)"
      options={{ paging: false, search: false }}
      emptyContent={<>No dependencies declared.</>}
      columns={[
        { title: 'Environment', field: 'environment' },
        { title: 'Component', render: x => <Link to={`/ssp/applications/${name}/components/${x.from}/dependencies`}>{x.from}</Link> },
        { title: 'Calls', render: x => `${x.application ?? name}/${x.component ?? ''}${x.endpoint ? ` (${x.endpoint})` : ''}` },
        { title: 'State', render: x => <PhaseChip phase={x.state} /> },
        { title: 'Address', render: x => (x.url ? <code>{x.url}</code> : x.message ?? '') },
      ]}
      data={rows}
    />
  );
};

const AppIncidents = ({ name }: { name: string }) => {
  const api = useApi(sspApiRef);
  const i = useLive(() => api.incidents(name), [api, name]);
  return <IncidentsTable items={i.value ?? []} loading={i.loading} showApplication={false} />;
};
