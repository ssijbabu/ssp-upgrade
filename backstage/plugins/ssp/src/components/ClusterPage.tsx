import { useParams } from 'react-router-dom';
import { useLive } from '../live';
import {
  Content,
  Grid,
  GridItem,
  Header,
  InfoCard,
  Link,
  Page,
  Progress,
  ResponseErrorPanel,
  StructuredMetadataTable,
  Table,
} from '../ui';
import { configApiRef, useApi } from '@backstage/core-plugin-api';
import { AddOn, Condition, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { age } from './common';

/** One cluster: what was requested, where it is, and its conditions. */
export const ClusterPage = () => {
  const { name = '' } = useParams();
  const api = useApi(sspApiRef);
  const config = useApi(configApiRef);
  const fleetRepo = config.getOptionalString('ssp.fleetRepoUrl');
  const { value: c, loading, error } = useLive(() => api.getCluster(name), [api, name]);
  const addOns = useLive(() => api.listAddOns(name), [api, name]);

  return (
    <Page themeId="tool">
      <Header title={name} type="Cluster" crumbs={[{ label: 'Clusters', to: '/ssp/clusters' }, { label: name }]} />
      <Content>
        {loading && <Progress />}
        {error && <ResponseErrorPanel error={error} />}
        {c && (
          <Grid>
            <GridItem span={6}>
              <InfoCard title="Request">
                <StructuredMetadataTable
                  metadata={{
                    Type: c.spec.type,
                    Team: c.spec.team,
                    Environment: `${c.spec.environment} (stack ${c.spec.stack})`,
                    Size: c.spec.size,
                    Version: c.spec.version,
                    'Defined in Git': fleetRepo ? (
                      <Link to={`${fleetRepo}/src/branch/main/clusters/${c.metadata.name}.yaml`}>
                        clusters/{c.metadata.name}.yaml
                      </Link>
                    ) : (
                      `clusters/${c.metadata.name}.yaml`
                    ),
                  }}
                />
              </InfoCard>
            </GridItem>
            <GridItem span={6}>
              <InfoCard title="Status">
                <StructuredMetadataTable
                  metadata={{
                    Phase: <PhaseChip phase={c.status?.phase} />,
                    Message: c.status?.message ?? '',
                    'Running version': c.status?.kubernetesVersion ?? '',
                    'Control plane': `${c.status?.controlPlane?.ready ?? 0}/${c.status?.controlPlane?.desired ?? 0} ready`,
                    Workers: `${c.status?.workers?.ready ?? 0}/${c.status?.workers?.desired ?? 0} ready`,
                    'Cluster API': c.status?.clusterRef
                      ? `${c.status.clusterRef.namespace}/${c.status.clusterRef.name}`
                      : '',
                  }}
                />
              </InfoCard>
            </GridItem>
            <GridItem span={12}>
              <Table<AddOn>
                title="Add-ons"
                isLoading={addOns.loading}
                emptyContent={<>No add-ons on this cluster yet.</>}
                options={{ paging: false, search: false }}
                columns={[
                  { title: 'Add-on', field: 'metadata.name' },
                  { title: 'Available', render: a => <PhaseChip phase={addOnState(a)} /> },
                  { title: 'Message', render: a => condition(a, 'Available')?.message ?? '' },
                ]}
                data={addOns.value ?? []}
              />
            </GridItem>
            <GridItem span={12}>
              <Table<Condition>
                title="Conditions"
                options={{ paging: false, search: false }}
                columns={[
                  { title: 'Type', field: 'type' },
                  { title: 'Status', field: 'status', render: c => <PhaseChip phase={c.status} /> },
                  { title: 'Reason', field: 'reason' },
                  { title: 'Message', field: 'message' },
                  { title: 'Since', field: 'lastTransitionTime', render: c => <span title={c.lastTransitionTime}>{age(c.lastTransitionTime)} ago</span> },
                ]}
                data={c.status?.conditions ?? []}
              />
            </GridItem>
          </Grid>
        )}
      </Content>
    </Page>
  );
};

function condition(a: AddOn, type: string): Condition | undefined {
  return a.status?.conditions?.find(x => x.type === type);
}

/** Shown with the same chips as cluster phases: Ready, Failed or Pending. */
function addOnState(a: AddOn): string {
  const c = condition(a, 'Available');
  if (c?.status === 'True') return 'Ready';
  if (c?.status === 'False') return 'Failed';
  return 'Pending';
}
