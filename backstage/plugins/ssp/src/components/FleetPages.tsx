import { Content, Header, Link, Page, ResponseErrorPanel, Table } from '../ui';
import { useLive } from '../live';
import { useApi } from '@backstage/core-plugin-api';
import { Box } from '@material-ui/core';
import { AddOnRow, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { BindingsTable, BuildsTable, IncidentsTable } from './tables';

/** Every incident of every application (SRE, Operator). */
export const IncidentsPage = () => {
  const api = useApi(sspApiRef);
  const i = useLive(() => api.incidents(), [api]);
  return (
    <Page themeId="tool">
      <Header title="Incidents" subtitle="Firing alerts of components, opened on their release bindings (environments with incidents on)." />
      <Content>
        {i.error && <ResponseErrorPanel error={i.error} />}
        <IncidentsTable items={i.value ?? []} loading={i.loading} title="All incidents" />
      </Content>
    </Page>
  );
};

/** What runs where and how healthy it is: deployments and cluster add-ons (SRE). */
export const HealthPage = () => {
  const api = useApi(sspApiRef);
  const bindings = useLive(() => api.bindings(), [api]);
  const addOns = useLive(() => api.addOns(), [api]);
  const broken = (addOns.value ?? []).filter(a => !a.available || a.degraded);
  return (
    <Page themeId="tool">
      <Header title="Health" subtitle="Every deployment of the non-production stack, unhealthy first, and the clusters' add-ons." />
      <Content>
        {bindings.error && <ResponseErrorPanel error={bindings.error} />}
        <BindingsTable title="Deployments" items={bindings.value ?? []} loading={bindings.loading} />
        <Box marginTop={3}>
          <Table<AddOnRow>
            title={`Add-ons: ${broken.length} of ${(addOns.value ?? []).length} not available`}
            isLoading={addOns.loading}
            options={{ paging: false, search: true }}
            columns={[
              { title: 'State', render: a => <PhaseChip phase={a.degraded ? 'Degraded' : a.available ? 'Available' : 'Progressing'} /> },
              { title: 'Cluster', render: a => <Link to={`/ssp/clusters/${a.cluster}`}>{a.cluster}</Link> },
              { title: 'Add-on', field: 'name' },
              { title: 'Detail', field: 'message' },
            ]}
            data={[...broken, ...(addOns.value ?? []).filter(a => a.available && !a.degraded)]}
          />
        </Box>
      </Content>
    </Page>
  );
};

/** Recent builds of every application (developers). */
export const BuildsPage = () => {
  const api = useApi(sspApiRef);
  const b = useLive(() => api.builds(100), [api]);
  return (
    <Page themeId="tool">
      <Header title="Builds" subtitle="Builds run on the build cluster for every push; open a component to build it now or read a build's logs." />
      <Content>
        {b.error && <ResponseErrorPanel error={b.error} />}
        <BuildsTable items={b.value ?? []} loading={b.loading} title="Latest builds" />
      </Content>
    </Page>
  );
};
