import {
  Content,
  Header,
  Link,
  Page,
  Progress,
  ResponseErrorPanel,
  Table,
  TableColumn,
} from '../ui';
import { useLive } from '../live';
import { useApi } from '@backstage/core-plugin-api';
import { KubernetesCluster, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { HeaderActionButton } from './common';

/** The type of each cluster: its provider and, per size, the estimated monthly cost (plan week 13). */
type TypeInfo = { provider: string; costs: Record<string, string | undefined> };

const columns = (types: Record<string, TypeInfo>): TableColumn<KubernetesCluster>[] => [
  {
    title: 'Name',
    field: 'metadata.name',
    render: c => <Link to={`/ssp/clusters/${c.metadata.name}`}>{c.metadata.name}</Link>,
  },
  { title: 'Team', field: 'spec.team' },
  { title: 'Environment', field: 'spec.environment' },
  { title: 'Type', field: 'spec.type' },
  { title: 'Provider', render: c => types[c.spec.type]?.provider ?? '' },
  { title: 'Est. cost / month', render: c => types[c.spec.type]?.costs[(c.spec as any).size ?? ''] ?? '' },
  { title: 'Version', field: 'spec.version' },
  { title: 'Phase', field: 'status.phase', render: c => <PhaseChip phase={c.status?.phase} /> },
  { title: 'Message', field: 'status.message' },
];

/** All cluster requests on the hub. */
export const ClustersPage = () => {
  const api = useApi(sspApiRef);
  const { value, loading, error } = useLive(async () => {
    const [clusters, types] = await Promise.all([api.listClusters(), api.listClusterTypes()]);
    const info: Record<string, TypeInfo> = {};
    for (const t of types) {
      const costs: Record<string, string | undefined> = {};
      for (const [size, s] of Object.entries<any>(t.spec?.sizes ?? {})) {
        costs[size] = s?.monthlyCost;
      }
      info[t.metadata.name] = { provider: t.spec?.provider ?? '', costs };
    }
    return { clusters, info };
  }, [api]);

  return (
    <Page themeId="tool">
      <Header title="Clusters" subtitle="Cluster requests on this hub. Request a cluster with a pull request to fleet-np.">
        <HeaderActionButton to="/ssp/create/default/ssp-request-cluster" label="Request a cluster" />
      </Header>
      <Content>
        {loading && <Progress />}
        {error && <ResponseErrorPanel error={error} />}
        {value && (
          <Table
            title={`${value.clusters.length} clusters`}
            options={{ paging: false, search: true }}
            columns={columns(value.info)}
            data={value.clusters}
          />
        )}
      </Content>
    </Page>
  );
};
