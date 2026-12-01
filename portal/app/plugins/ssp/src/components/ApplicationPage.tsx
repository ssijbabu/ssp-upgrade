import { useParams } from 'react-router-dom';
import { useLive } from '../live';
import {
  Button, Content, Grid, GridItem, Header, HeaderLabel, Icons, InfoCard, Link, Page, Progress, ResponseErrorPanel, StructuredMetadataTable,
  Table, TabbedLayout,
} from '../ui';
import { useApi } from '@backstage/core-plugin-api';
import { ComponentReleases, Condition, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { appStage } from './ApplicationsPage';
import { bindingState } from './ComponentPage';
import { CellDiagram } from './CellDiagram';
import { age, environmentOrder } from './common';
import { useSlotTabs } from '../modules';

/** The scaffolder form of a template, with fields filled in. */
export function templateLink(template: string, formData?: Record<string, unknown>): string {
  const q = formData ? `?formData=${encodeURIComponent(JSON.stringify(formData))}` : '';
  return `/ssp/create/default/${template}${q}`;
}

/** One application (OpenChoreo's project): its components, where they run, and modules' sections. */
export const ApplicationPage = () => {
  const { name = '' } = useParams();
  const api = useApi(sspApiRef);
  const { value: a, loading, error } = useLive(() => api.getApplication(name), [api, name]);
  const components = useLive(() => api.listComponents(name), [api, name]);
  const pipeline = useLive(() => api.pipeline(), [api]);
  const repo = useLive(() => api.repository(name), [api, name]);
  const sections = useSlotTabs('application.section', { application: name });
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
                      Repository: repo.value?.url
                        ? <Link to={repo.value.url}>{repo.value.url}</Link>
                        : repo.value?.note ?? 'none',
                      'Git host': repo.value?.host ?? 'none',
                      'Onboarded by': repo.value?.definedIn?.url ? (
                        <Link to={repo.value.definedIn.url}>{repo.value.definedIn.label}</Link>
                      ) : repo.value?.definedIn?.label ?? `applications/${a.metadata.name}.yaml`,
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
          <TabbedLayout.Route path="/dependencies" title="Dependencies">
            <DependenciesTab name={name} items={items} />
          </TabbedLayout.Route>
          {/* Resources and other application sections come from modules (ADR-014). */}
          {sections.map(t => (
            <TabbedLayout.Route key={t.key} path={t.path} title={t.title}>
              {t.node}
            </TabbedLayout.Route>
          ))}
        </TabbedLayout>
      )}
    </Page>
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

