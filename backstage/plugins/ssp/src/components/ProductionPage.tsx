import { Content, Header, Link, Page, Progress, ResponseErrorPanel, Table, WarningPanel } from '../ui';
import { useLive } from '../live';
import { useApi } from '@backstage/core-plugin-api';
import { ProductionRow, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';

/**
 * Production, read-only (plan week 12): what runs in pr, what waits (change window, rebuild), and
 * the releases waiting for an Operator in releases-pr. Nothing here changes production: that is a
 * pull request to releases-pr, made with `kubectl ssp release export`.
 */
export const ProductionPage = () => {
  const api = useApi(sspApiRef);
  const { value, loading, error } = useLive(() => api.production(), [api]);
  return (
    <Page themeId="tool">
      <Header title="Production" subtitle="Read-only. Changes go through releases-pr and an Operator's approval." />
      <Content>
        {loading && <Progress />}
        {error && <ResponseErrorPanel error={error} />}
        {value?.note && <WarningPanel title={value.note} />}
        {value && (
          <>
            <Table
              title={`${value.pullRequests.length} releases waiting for an Operator`}
              options={{ paging: false, search: false }}
              columns={[
                { title: 'Pull request', render: (p: any) => <Link to={p.url}>#{p.number}</Link> },
                { title: 'Release', field: 'title' },
                { title: 'Exported by', field: 'user' },
              ]}
              data={value.pullRequests}
            />
            <Table<ProductionRow>
              title={`${value.items.length} production bindings`}
              options={{ paging: false, search: true }}
              columns={[
                { title: 'Application', field: 'application' },
                { title: 'Component', field: 'component' },
                { title: 'Runs', field: 'release' },
                { title: 'Waiting', field: 'pendingRelease' },
                { title: 'State', field: 'state', render: r => <PhaseChip phase={r.state} /> },
                {
                  title: 'Rebuild',
                  render: r =>
                    r.rebuiltImage
                      ? `${r.rebuiltImage.split('@')[1]?.slice(0, 19) ?? r.rebuiltImage}${
                          r.reproducible === undefined ? '' : r.reproducible ? ' (same digest as non-production)' : ' (digest differs)'
                        }`
                      : '',
                },
                { title: 'Clusters', render: r => r.clusters.map(c => `${c.name}: ${c.state}`).join(', ') },
                { title: 'Message', field: 'message' },
              ]}
              data={value.items}
            />
          </>
        )}
      </Content>
    </Page>
  );
};
