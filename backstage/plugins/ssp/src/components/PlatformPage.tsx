import { useParams } from 'react-router-dom';
import { useLive } from '../live';
import { Button, Content, Header, Icons, Page, Progress, ResponseErrorPanel, Table, Tile, Tiles } from '../ui';
import { useApi } from '@backstage/core-plugin-api';
import { sspApiRef } from '../api';
import { PhaseChip } from './PhaseChip';
import { age, DefinitionButton, HeaderActionButton } from './common';

/** What platform engineers publish, kind by kind (OpenChoreo's Platform page). */
export const PlatformPage = () => {
  const api = useApi(sspApiRef);
  const kinds = useLive(() => api.platform(), [api]);
  return (
    <Page themeId="tool">
      <Header title="Platform" subtitle="What teams build on. Every change is a pull request to platform or fleet-np." />
      <Content>
        {kinds.loading && <Progress />}
        {kinds.error && <ResponseErrorPanel error={kinds.error} />}
        <Tiles>
          {(kinds.value ?? []).map(k => (
            <Tile
              key={k.key}
              to={`/ssp/platform/${k.key}`}
              icon={Icons.layers}
              title={k.title}
              count={k.count ?? 0}
              text={k.description}
              meta={<>{k.kind} · {k.repo}</>}
            />
          ))}
          <Tile to="/ssp/clusters" icon={Icons.cluster} title="Clusters" text="Requested clusters, their phase and add-ons." meta="KubernetesCluster · fleet-np" />
        </Tiles>
      </Content>
    </Page>
  );
};

/** A one-line summary of a platform object, per kind. */
function summary(kind: string, o: any): string {
  const s = o.spec ?? {};
  switch (kind) {
    case 'ClusterType':
      return [s.provider, s.sizes && `sizes ${Object.keys(s.sizes).join(', ')}`, s.environments && `environments ${s.environments.join(', ')}`, s.kubernetesVersions && `versions ${s.kubernetesVersions.join(', ')}`].filter(Boolean).join(' · ');
    case 'Environment':
      return [`stack ${s.stack}`, s.production ? 'production' : 'non-production', s.gateway?.host].filter(Boolean).join(' · ');
    case 'PromotionPath':
      return `${s.source} → ${(s.targets ?? []).join(', ')}`;
    case 'ClusterComponentType':
      return `workload ${s.workloadType ?? ''} · ${(s.resources ?? []).length} resources · traits ${(s.allowedTraits ?? []).join(', ') || 'any'}`;
    case 'ClusterTrait':
      return `${(s.creates ?? []).length} creates · ${(s.patches ?? []).length} patches`;
    case 'ClusterEndpointType':
      return `visibilities ${Object.keys(s.visibilities ?? {}).join(', ')}`;
    case 'ClusterResourceType':
      return `${(s.resources ?? []).length} resources · outputs ${Object.keys(s.outputs ?? {}).join(', ')}`;
    case 'ApplicationType':
      return `${(s.resources ?? []).length} resources per cluster`;
    case 'BuildTemplate':
      return `parameters ${Object.keys(s.parameters?.openAPIV3Schema?.properties ?? s.parameters ?? {}).join(', ') || 'none'}`;
    default:
      return o.metadata?.annotations?.['ssp.io/description'] ?? '';
  }
}

export const PlatformKindPage = () => {
  const { kind = '' } = useParams();
  const api = useApi(sspApiRef);
  const data = useLive(() => api.platformObjects(kind), [api, kind]);
  const k = data.value?.kind;
  return (
    <Page themeId="tool">
      <Header title={k?.title ?? kind} subtitle={k?.description} crumbs={[{ label: 'Platform', to: '/ssp/platform' }, { label: k?.title ?? kind }]}>
        {k?.repoUrl && <Button to={k.repoUrl} icon={Icons.git}>{k.repo}</Button>}
        {k && <HeaderActionButton to={`/ssp/create/default/${k.template}`} label={`Create ${k.title.replace(/s$/, '').toLowerCase()}`} />}
      </Header>
      <Content>
        {data.loading && <Progress />}
        {data.error && <ResponseErrorPanel error={data.error} />}
        {k && (
          <>
            <Table<any>
              title={`${k.kind} on the hub`}
              options={{ paging: false, search: true }}
              columns={[
                { title: 'Name', render: o => <strong>{o.metadata.name}</strong>, sortValue: o => o.metadata.name },
                { title: 'Summary', render: o => summary(k.kind, o) },
                { title: 'Status', render: o => {
                  const ready = (o.status?.conditions ?? []).find((c: any) => c.type === 'Ready');
                  return ready ? <PhaseChip phase={ready.status === 'True' ? 'Ready' : ready.reason} /> : '';
                } },
                { title: 'Age', render: o => age(o.metadata.creationTimestamp) },
                { title: '', render: o => <DefinitionButton title={`${k.kind} ${o.metadata.name}`} object={o} /> },
              ]}
              data={data.value?.items ?? []}
            />
          </>
        )}
      </Content>
    </Page>
  );
};
