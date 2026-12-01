import { Content, Header, Link, Page, Progress, ResponseErrorPanel, Table, WarningPanel } from '../ui';
import { useLive } from '../live';
import { useApi } from '@backstage/core-plugin-api';
import { RequestStatus, sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';

/**
 * Where each cluster and application request is (plan week 4, day 18): an open pull request to
 * this stack's folder of the fleet repository (ADR-015), then the hub's status until Ready.
 */
export const RequestsPage = () => {
  const api = useApi(sspApiRef);
  const { value, loading, error } = useLive(() => api.listRequests(), [api]);
  return (
    <Page themeId="tool">
      <Header title="Requests" subtitle="Cluster and application requests, from pull request to Ready." />
      <Content>
        {loading && <Progress />}
        {error && <ResponseErrorPanel error={error} />}
        {value?.note && <WarningPanel title={value.note} />}
        {value && (
          <Table<RequestStatus>
            title={`${value.items.length} requests`}
            options={{ paging: false, search: true }}
            columns={[
              { title: 'Kind', field: 'kind' },
              {
                title: 'Name',
                field: 'name',
                render: r =>
                  r.stage === 'PullRequestOpen' ? r.name : <Link to={`/ssp/${r.kind}s/${r.name}`}>{r.name}</Link>,
              },
              { title: 'Stage', field: 'stage', render: r => <PhaseChip phase={r.stage} /> },
              {
                title: 'Pull request',
                render: r =>
                  r.pullRequest ? (
                    <Link to={r.pullRequest.url}>
                      #{r.pullRequest.number} by {r.pullRequest.user}
                    </Link>
                  ) : (
                    'merged'
                  ),
              },
              { title: 'Message', field: 'message' },
            ]}
            data={value.items}
          />
        )}
      </Content>
    </Page>
  );
};
