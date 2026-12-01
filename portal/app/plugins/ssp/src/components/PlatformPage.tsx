import { useParams } from 'react-router-dom';
import { useLive } from '../live';
import { Button, Content, Header, Icons, Page, Progress, ResponseErrorPanel, Section, Table, Tile, Tiles } from '../ui';
import { useApi } from '@backstage/core-plugin-api';
import { ModuleStatusRow, sspApiRef } from '../api';
import { Slot } from '../modules';
import { PhaseChip } from './PhaseChip';
import { age, DefinitionButton, HeaderActionButton, useAction } from './common';

/** What platform engineers publish, kind by kind (OpenChoreo's Platform page). */
export const PlatformPage = () => {
  const api = useApi(sspApiRef);
  const kinds = useLive(() => api.platform(), [api]);
  return (
    <Page themeId="tool">
      <Header title="Platform" subtitle="What teams build on. Every change is a pull request to the platform or fleet repository." />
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
          <Tile to="/ssp/clusters" icon={Icons.cluster} title="Clusters" text="Requested clusters, their phase and add-ons." meta="KubernetesCluster · fleet" />
        </Tiles>
        <ModulesSection />
        <Slot name="platform.section" ctx={{}} wrap="cards" />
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

/**
 * The modules of this hub (ADR-012): version, state per plane, what uses them. Enable, disable and
 * upgrade open pull requests to modules/<name>.yaml in the platform repository.
 */
const ModulesSection = () => {
  const api = useApi(sspApiRef);
  const modules = useLive(() => api.moduleStatus(), [api]);
  const [run, message] = useAction();
  const upgrade = (m: ModuleStatusRow) => {
    const version = window.prompt(`Upgrade ${m.name} from ${m.version} to version:`, m.version);
    if (version && version !== m.version) run(`Upgrade ${m.name} to ${version}`, () => api.changeModule(m.name, { version }));
  };
  return (
    <Section title="Modules">
      {message}
      {modules.error && <ResponseErrorPanel error={modules.error} />}
      <Table<ModuleStatusRow>
        isLoading={modules.loading}
        options={{ paging: false, search: false }}
        emptyContent="No modules: this hub runs core only."
        columns={[
          { title: 'Module', field: 'name' },
          { title: 'Version', render: m => (m.observedVersion && m.observedVersion !== m.version ? `${m.observedVersion} → ${m.version}` : m.version ?? '') },
          { title: 'State', render: m => <PhaseChip phase={m.enabled ? m.phase : 'Disabled'} /> },
          {
            title: 'Planes',
            render: m => (
              <span className="ssp-small">
                {m.planes.control ? `control ${m.planes.control.ready ? 'ready' : 'not ready'}` : ''}
                {(m.planes.addOns ?? []).map(a => ` · ${a.name} ${a.available}/${a.clusters}`).join('')}
                {m.planes.experience ? ` · ${m.planes.experience.views} views, ${m.planes.experience.forms} forms` : ''}
              </span>
            ),
          },
          { title: 'In use by', render: m => m.inUse.map(u => `${u.count} ${u.what}`).join('; ') },
          {
            title: '',
            render: m => (
              <span className="ssp-row" style={{ gap: 6 }}>
                {m.name !== 'core' && (
                  <Button small onClick={() => run(`${m.enabled ? 'Disable' : 'Enable'} ${m.name}`, () => api.changeModule(m.name, { enabled: !m.enabled }))}>
                    {m.enabled ? 'Disable' : 'Enable'}
                  </Button>
                )}
                {m.name !== 'core' && <Button small onClick={() => upgrade(m)}>Upgrade</Button>}
              </span>
            ),
          },
        ]}
        data={modules.value ?? []}
      />
    </Section>
  );
};
