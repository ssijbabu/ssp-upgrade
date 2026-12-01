import { Content, Header, Link, Page, Progress, ResponseErrorPanel, Table } from '../ui';
import { useLive } from '../live';
import { useApi } from '@backstage/core-plugin-api';
import { Application, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { HeaderActionButton } from './common';

export function appStage(a: Application): string {
  if (a.metadata.deletionTimestamp) return 'Deleting';
  const ready = a.status?.conditions?.find(c => c.type === 'Ready');
  return ready?.status === 'True' ? 'Ready' : 'Onboarding';
}

/** All applications onboarded on this hub. */
export const ApplicationsPage = () => {
  const api = useApi(sspApiRef);
  const { value, loading, error } = useLive(() => api.listApplications(), [api]);
  return (
    <Page themeId="tool">
      <Header title="Applications" subtitle="Applications onboarded on this hub. Onboard one with a pull request to the fleet repository.">
        <HeaderActionButton to="/ssp/create/default/ssp-onboard-application" label="Onboard application" />
      </Header>
      <Content>
        {loading && <Progress />}
        {error && <ResponseErrorPanel error={error} />}
        {value && (
          <Table<Application>
            title={`${value.length} applications`}
            options={{ paging: false, search: true }}
            columns={[
              { title: 'Name', field: 'metadata.name', render: a => <Link to={`/ssp/applications/${a.metadata.name}`}>{a.metadata.name}</Link> },
              { title: 'Team', field: 'spec.owner.team' },
              { title: 'Type', field: 'spec.type' },
              { title: 'Cluster sets', render: a => (a.spec.clusterSets ?? []).join(', ') },
              { title: 'Clusters', render: a => (a.status?.clusters ?? []).join(', ') },
              { title: 'Status', render: a => <PhaseChip phase={appStage(a)} /> },
            ]}
            data={value}
          />
        )}
      </Content>
    </Page>
  );
};
