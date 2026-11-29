// The catalog in the portal's style: an explorer with kinds as tabs above the table and filters in
// the column headers, an entity page, registering a catalog file, and the documented entities.
import { useMemo, useState } from 'react';
import { useLive } from '../live';
import { useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { stringify } from 'yaml';
import { useApi } from '@backstage/core-plugin-api';
import { catalogApiRef } from '@backstage/plugin-catalog-react';
import { CompoundEntityRef, Entity, parseEntityRef, stringifyEntityRef } from '@backstage/catalog-model';
import {
  Background, Controls, Edge, Handle, MarkerType, Node, NodeProps, Position, ReactFlow, ReactFlowProvider,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import {
  Button, Callout, CodeSnippet, Content, EmptyState, Grid, GridItem, Header, HeaderLabel, Icons, InfoCard, Link, Page,
  Progress, ResponseErrorPanel, Segmented, StatusBadge, StructuredMetadataTable, TabbedLayout, Table, TableColumn, Tag,
} from '../ui';

/* ---------- Entity helpers ---------- */

const KIND_ORDER = ['Component', 'API', 'System', 'Domain', 'Resource', 'Group', 'User', 'Template', 'Location'];

export const KIND_ICON: Record<string, keyof typeof Icons> = {
  Component: 'box', API: 'api', System: 'apps', Domain: 'layers', Resource: 'cluster', Group: 'users', User: 'user',
  Template: 'plus', Location: 'link',
};

const plural = (kind: string) => (kind === 'API' ? 'APIs' : kind.endsWith('s') ? kind : `${kind}s`);

/** The page of an entity in the portal. */
export function entityPath(e: Entity | CompoundEntityRef): string {
  const ref = 'metadata' in e ? { kind: e.kind, namespace: e.metadata.namespace ?? 'default', name: e.metadata.name } : e;
  return `/ssp/catalog/${ref.namespace ?? 'default'}/${ref.kind.toLowerCase()}/${ref.name}`;
}

/** "group:default/payments" → "payments"; other namespaces are kept. */
export function shortRef(ref?: string, defaultKind?: string): string {
  if (!ref) return '';
  try {
    const r = parseEntityRef(ref, { defaultKind: defaultKind ?? 'group', defaultNamespace: 'default' });
    return r.namespace === 'default' ? r.name : `${r.namespace}/${r.name}`;
  } catch {
    return ref;
  }
}

const RefLink = ({ entityRef, defaultKind }: { entityRef?: string; defaultKind: string }) => {
  if (!entityRef) return <span className="ssp-muted">—</span>;
  try {
    const r = parseEntityRef(entityRef, { defaultKind, defaultNamespace: 'default' });
    return <Link to={entityPath(r)}>{shortRef(entityRef, defaultKind)}</Link>;
  } catch {
    return <>{entityRef}</>;
  }
};

/** Where the portal shows this entity as an SSP object (application, component, cluster, template). */
export function sspPath(e: Entity): { to: string; label: string } | undefined {
  const a = e.metadata.annotations ?? {};
  if (e.kind === 'Component' && a['ssp.io/application'] && a['ssp.io/component']) {
    return { to: `/ssp/applications/${a['ssp.io/application']}/components/${a['ssp.io/component']}`, label: 'Open component' };
  }
  if (e.kind === 'System' && a['ssp.io/application']) return { to: `/ssp/applications/${a['ssp.io/application']}`, label: 'Open application' };
  if (a['ssp.io/cluster']) return { to: `/ssp/clusters/${a['ssp.io/cluster']}`, label: 'Open cluster' };
  if (e.kind === 'Template') return { to: `/ssp/create/${e.metadata.namespace ?? 'default'}/${e.metadata.name}`, label: 'Use template' };
  return undefined;
}

function sourceUrl(e: Entity): string | undefined {
  const a = e.metadata.annotations ?? {};
  const loc = a['backstage.io/view-url'] ?? a['backstage.io/source-location'] ?? a['backstage.io/managed-by-location'];
  if (!loc) return undefined;
  const url = loc.replace(/^url:/, '');
  return /^https?:\/\//.test(url) ? url : undefined;
}

const relationsOf = (e: Entity, type: string) => (e.relations ?? []).filter(r => r.type === type).map(r => r.targetRef);

/* ---------- Explorer ---------- */

const NameCell = ({ e }: { e: Entity }) => (
  <span className="ssp-row" style={{ gap: 10, flexWrap: 'nowrap' }}>
    <span className="ssp-entity-icon">{Icons[KIND_ICON[e.kind] ?? 'box']}</span>
    <span style={{ minWidth: 0 }}>
      <Link to={entityPath(e)} className="ssp-cell-title">{e.metadata.title ?? e.metadata.name}</Link>
      {e.metadata.description && <div className="ssp-cell-sub" title={e.metadata.description}>{e.metadata.description}</div>}
    </span>
  </span>
);

const tags = (e: Entity) => (e.metadata.tags ?? []).map(t => <Tag key={t}>{t}</Tag>);

function columnsFor(kind: string): TableColumn<Entity>[] {
  const s = (e: Entity) => (e.spec ?? {}) as Record<string, any>;
  const name: TableColumn<Entity> = { title: 'Name', render: e => <NameCell e={e} />, sortValue: e => e.metadata.title ?? e.metadata.name };
  const owner: TableColumn<Entity> = {
    title: 'Owner', render: e => <RefLink entityRef={s(e).owner} defaultKind="group" />, filter: e => shortRef(s(e).owner), sortValue: e => shortRef(s(e).owner),
  };
  const system: TableColumn<Entity> = {
    title: 'System', render: e => <RefLink entityRef={s(e).system} defaultKind="system" />, filter: e => shortRef(s(e).system, 'system'), sortValue: e => s(e).system,
  };
  const type: TableColumn<Entity> = { title: 'Type', render: e => s(e).type ?? '', filter: e => s(e).type, sortValue: e => s(e).type };
  const lifecycle: TableColumn<Entity> = {
    title: 'Lifecycle', render: e => (s(e).lifecycle ? <StatusBadge label={s(e).lifecycle} tone={s(e).lifecycle === 'production' ? 'ok' : s(e).lifecycle === 'deprecated' ? 'warn' : 'neutral'} /> : ''),
    filter: e => s(e).lifecycle, sortValue: e => s(e).lifecycle,
  };
  const tagCol: TableColumn<Entity> = { title: 'Tags', render: tags, filter: e => e.metadata.tags ?? [] };
  switch (kind) {
    case 'Component':
    case 'API':
      return [name, system, owner, type, lifecycle, tagCol];
    case 'Resource':
      return [name, system, owner, type, tagCol];
    case 'System':
      return [name, owner, { title: 'Domain', render: e => <RefLink entityRef={s(e).domain} defaultKind="domain" />, filter: e => shortRef(s(e).domain, 'domain') }, tagCol];
    case 'Domain':
      return [name, owner, tagCol];
    case 'Group':
      return [
        name,
        type,
        { title: 'Parent', render: e => <RefLink entityRef={s(e).parent} defaultKind="group" />, filter: e => shortRef(s(e).parent) },
        { title: 'Members', render: e => relationsOf(e, 'hasMember').length, sortValue: e => relationsOf(e, 'hasMember').length },
      ];
    case 'User':
      return [
        name,
        { title: 'Email', render: e => s(e).profile?.email ?? '' },
        { title: 'Groups', render: e => relationsOf(e, 'memberOf').map(r => <Tag key={r}>{shortRef(r)}</Tag>), filter: e => relationsOf(e, 'memberOf').map(r => shortRef(r)) },
      ];
    case 'Template':
      return [
        name, type, owner, tagCol,
        { title: '', render: e => <Button small to={`/ssp/create/${e.metadata.namespace ?? 'default'}/${e.metadata.name}`}>Use</Button> },
      ];
    case 'Location':
      return [name, { title: 'Targets', render: e => <code>{[s(e).target, ...(s(e).targets ?? [])].filter(Boolean).join(', ')}</code> }];
    default:
      return [name, owner, type, tagCol];
  }
}

/** Every entity of one kind; the kinds are tabs above the table. */
export const CatalogPage = ({ kind: fixedKind }: { kind?: string }) => {
  const catalog = useApi(catalogApiRef);
  const [params, setParams] = useSearchParams();
  const kind = fixedKind ?? params.get('kind') ?? 'Component';
  const facets = useLive(async () => (await catalog.getEntityFacets({ facets: ['kind'] })).facets.kind ?? [], [catalog]);
  const entities = useLive(async () => (await catalog.getEntities({ filter: { kind } })).items, [catalog, kind]);
  const counts = new Map((facets.value ?? []).map(f => [f.value, f.count]));
  const kinds = [...KIND_ORDER.filter(k => counts.has(k)), ...[...counts.keys()].filter(k => !KIND_ORDER.includes(k)).sort()];
  if (!kinds.includes(kind)) kinds.unshift(kind);
  const columns = useMemo(() => columnsFor(kind), [kind]);
  return (
    <Page>
      <Header
        title={fixedKind ? plural(fixedKind) : 'Catalog'}
        subtitle={
          fixedKind === 'API'
            ? 'The APIs components provide and consume.'
            : 'Everything teams own: components, APIs, systems, resources, groups and the templates that create them.'
        }
      >
        <Button to="/ssp/catalog-import" icon={Icons.upload}>Register</Button>
      </Header>
      <Content>
        {entities.error && <ResponseErrorPanel error={entities.error} />}
        <Table<Entity>
          toolbar={
            fixedKind ? (
              <span>
                {plural(fixedKind)} <span className="ssp-table-count">{entities.value?.length ?? ''}</span>
              </span>
            ) : (
              <Segmented
                label="Kind"
                value={kind}
                onChange={k => setParams({ kind: k })}
                options={kinds.map(k => ({ value: k, label: plural(k), count: counts.get(k) }))}
              />
            )
          }
          isLoading={entities.loading}
          options={{ search: true, paging: true, pageSize: 25 }}
          columns={columns}
          data={entities.value ?? []}
          emptyContent={`No ${plural(kind).toLowerCase()} in the catalog.`}
        />
      </Content>
    </Page>
  );
};

/* ---------- Entity page ---------- */

const RELATION_LABEL: Record<string, string> = {
  ownedBy: 'Owned by', ownerOf: 'Owns', partOf: 'Part of', hasPart: 'Has part', dependsOn: 'Depends on', dependencyOf: 'Dependency of',
  providesApi: 'Provides API', apiProvidedBy: 'API provided by', consumesApi: 'Consumes API', apiConsumedBy: 'API consumed by',
  memberOf: 'Member of', hasMember: 'Members', childOf: 'Child of', parentOf: 'Parent of',
};

/** Relations shown on the left of the diagram (what this entity belongs to or uses). */
const UPSTREAM = new Set(['ownedBy', 'partOf', 'childOf', 'memberOf', 'dependsOn', 'consumesApi', 'apiProvidedBy']);

type RelNode = Node<{ label: string; kind: string; center?: boolean; to?: string }>;

const EntityNode = ({ data }: NodeProps<RelNode>) => (
  <div className={`ssp-rel-node${data.center ? ' is-center' : ''}`} title={data.label}>
    <Handle type="target" position={Position.Left} style={{ opacity: 0 }} />
    <span className="ssp-entity-icon">{Icons[KIND_ICON[data.kind] ?? 'box']}</span>
    <span style={{ minWidth: 0 }}>
      <div className="ssp-rel-kind">{data.kind}</div>
      <div className="ssp-rel-name">{data.label}</div>
    </span>
    <Handle type="source" position={Position.Right} style={{ opacity: 0 }} />
  </div>
);

const nodeTypes = { entity: EntityNode };

const RelationsDiagram = ({ entity }: { entity: Entity }) => {
  const navigate = useNavigate();
  const { nodes, edges } = useMemo(() => {
    const me = stringifyEntityRef(entity);
    const rels = (entity.relations ?? []).filter(r => r.targetRef !== me);
    const left = rels.filter(r => UPSTREAM.has(r.type));
    const right = rels.filter(r => !UPSTREAM.has(r.type));
    const n: RelNode[] = [{ id: me, type: 'entity', position: { x: 380, y: Math.max(left.length, right.length, 1) * 40 - 30 }, data: { label: entity.metadata.title ?? entity.metadata.name, kind: entity.kind, center: true } }];
    const e: Edge[] = [];
    const place = (list: typeof rels, x: number, up: boolean) =>
      list.forEach((r, i) => {
        const ref = parseEntityRef(r.targetRef);
        const id = `${r.type}:${r.targetRef}`;
        const kind = ref.kind.charAt(0).toUpperCase() + ref.kind.slice(1);
        n.push({ id, type: 'entity', position: { x, y: i * 80 }, data: { label: ref.name, kind: kind === 'Api' ? 'API' : kind, to: entityPath(ref) } });
        e.push({
          id: `e-${id}`, source: up ? id : me, target: up ? me : id, label: RELATION_LABEL[r.type] ?? r.type,
          markerEnd: { type: MarkerType.ArrowClosed }, style: { stroke: 'var(--ssp-border-strong)' },
          labelStyle: { fontSize: 11, fill: 'var(--ssp-muted)' }, labelBgStyle: { fill: 'var(--ssp-surface)' },
        });
      });
    place(left, 0, true);
    place(right, 760, false);
    return { nodes: n, edges: e };
  }, [entity]);
  if (nodes.length === 1) return <EmptyState title="No relations">This entity is not related to anything in the catalog.</EmptyState>;
  return (
    <div className="ssp-panel" style={{ height: Math.max(360, nodes.length * 44 + 120) }}>
      <ReactFlowProvider>
        <ReactFlow
          nodes={nodes}
          edges={edges}
          nodeTypes={nodeTypes}
          fitView
          fitViewOptions={{ padding: 0.2, maxZoom: 1 }}
          nodesDraggable={false}
          nodesConnectable={false}
          onNodeClick={(_, node) => node.data.to && navigate(node.data.to)}
          proOptions={{ hideAttribution: true }}
        >
          <Background gap={20} size={1} color="var(--ssp-border)" />
          <Controls showInteractive={false} />
        </ReactFlow>
      </ReactFlowProvider>
    </div>
  );
};

const RelationsList = ({ entity }: { entity: Entity }) => {
  const groups = new Map<string, string[]>();
  for (const r of entity.relations ?? []) groups.set(r.type, [...(groups.get(r.type) ?? []), r.targetRef]);
  if (!groups.size) return <span className="ssp-muted ssp-small">No relations.</span>;
  return (
    <StructuredMetadataTable
      metadata={Object.fromEntries(
        [...groups.entries()].map(([type, refs]) => [
          RELATION_LABEL[type] ?? type,
          <span key={type} className="ssp-row" style={{ gap: 4 }}>
            {refs.map(ref => {
              const r = parseEntityRef(ref);
              return <Link key={ref} className="ssp-tag" to={entityPath(r)}>{r.kind === 'group' || r.kind === 'user' ? r.name : `${r.kind}:${r.name}`}</Link>;
            })}
          </span>,
        ]),
      )}
    />
  );
};

/** One catalog entity: about, relations and its definition. */
export const EntityPage = () => {
  const { namespace = 'default', kind = '', name = '' } = useParams();
  const catalog = useApi(catalogApiRef);
  const data = useLive(() => catalog.getEntityByRef({ kind, namespace, name }), [catalog, kind, namespace, name]);
  const e = data.value;
  const s = (e?.spec ?? {}) as Record<string, any>;
  const kindTitle = e?.kind ?? kind;
  const ssp = e && sspPath(e);
  const source = e && sourceUrl(e);
  return (
    <Page>
      <Header
        title={e?.metadata.title ?? name}
        type={kindTitle}
        subtitle={e?.metadata.description}
        crumbs={[{ label: 'Catalog', to: '/ssp/catalog' }, { label: plural(kindTitle), to: `/ssp/catalog?kind=${kindTitle}` }, { label: e?.metadata.title ?? name }]}
      >
        {s.owner && <HeaderLabel label="Owner" value={<RefLink entityRef={s.owner} defaultKind="group" />} />}
        {s.system && <HeaderLabel label="System" value={<RefLink entityRef={s.system} defaultKind="system" />} />}
        {s.type && <HeaderLabel label="Type" value={s.type} />}
        {s.lifecycle && <HeaderLabel label="Lifecycle" value={s.lifecycle} />}
        {source && <Button to={source} icon={Icons.git}>Source</Button>}
        {ssp && <Button primary to={ssp.to} icon={Icons.arrow}>{ssp.label}</Button>}
      </Header>
      {data.loading && <Progress />}
      {data.error && <Content><ResponseErrorPanel error={data.error} /></Content>}
      {!data.loading && !data.error && !e && (
        <Content><Callout tone="warn" title="Not in the catalog">{`${kind}:${namespace}/${name}`} does not exist (any more).</Callout></Content>
      )}
      {e && (
        <TabbedLayout>
          <TabbedLayout.Route path="/" title="Overview">
            <Grid>
              <GridItem span={6}>
                <InfoCard title="About">
                  <StructuredMetadataTable
                    metadata={{
                      Kind: e.kind,
                      Namespace: e.metadata.namespace ?? 'default',
                      ...(s.type ? { Type: s.type } : {}),
                      ...(s.owner ? { Owner: <RefLink entityRef={s.owner} defaultKind="group" /> } : {}),
                      ...(s.system ? { System: <RefLink entityRef={s.system} defaultKind="system" /> } : {}),
                      ...(s.domain ? { Domain: <RefLink entityRef={s.domain} defaultKind="domain" /> } : {}),
                      ...(s.lifecycle ? { Lifecycle: s.lifecycle } : {}),
                      ...(s.profile?.email ? { Email: s.profile.email } : {}),
                      Tags: tags(e).length ? <span>{tags(e)}</span> : '',
                    }}
                  />
                </InfoCard>
              </GridItem>
              <GridItem span={6}>
                <InfoCard title="Relations" deepLink={{ title: 'See the diagram', link: 'relations' }}>
                  <RelationsList entity={e} />
                </InfoCard>
              </GridItem>
              {(e.metadata.links ?? []).length > 0 && (
                <GridItem span={12}>
                  <InfoCard title="Links">
                    <div className="ssp-row">
                      {(e.metadata.links ?? []).map(l => (
                        <Button key={l.url} small to={l.url} icon={Icons.link}>{l.title ?? l.url}</Button>
                      ))}
                    </div>
                  </InfoCard>
                </GridItem>
              )}
              {e.kind === 'API' && s.definition && (
                <GridItem span={12}>
                  <InfoCard title="API definition" subheader={s.type}>
                    <CodeSnippet text={String(s.definition)} showCopyCodeButton />
                  </InfoCard>
                </GridItem>
              )}
            </Grid>
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/relations" title="Relations">
            <RelationsDiagram entity={e} />
          </TabbedLayout.Route>
          <TabbedLayout.Route path="/definition" title="Definition">
            <CodeSnippet text={stringify({ apiVersion: e.apiVersion, kind: e.kind, metadata: e.metadata, spec: e.spec })} showCopyCodeButton />
          </TabbedLayout.Route>
        </TabbedLayout>
      )}
    </Page>
  );
};

/* ---------- Register ---------- */

/** Adds a catalog file to the catalog: analyse first (what it holds), then import. */
export const RegisterPage = () => {
  const catalog = useApi(catalogApiRef);
  const [url, setUrl] = useState('');
  const [state, setState] = useState<{ phase: 'idle' | 'busy' | 'analysed' | 'done'; entities?: Entity[]; exists?: boolean; error?: string }>({ phase: 'idle' });
  const analyse = async () => {
    setState({ phase: 'busy' });
    try {
      const r = await catalog.addLocation({ type: 'url', target: url.trim(), dryRun: true });
      setState({ phase: 'analysed', entities: r.entities, exists: r.exists });
    } catch (err: any) {
      setState({ phase: 'idle', error: err.message });
    }
  };
  const register = async () => {
    setState(s => ({ ...s, phase: 'busy' }));
    try {
      const r = await catalog.addLocation({ type: 'url', target: url.trim() });
      setState({ phase: 'done', entities: r.entities });
    } catch (err: any) {
      setState(s => ({ ...s, phase: 'analysed', error: err.message }));
    }
  };
  return (
    <Page>
      <Header
        title="Register"
        subtitle="Add a catalog file (catalog-info.yaml) from a repository. Its entities appear in the catalog and stay in sync with the file."
        crumbs={[{ label: 'Catalog', to: '/ssp/catalog' }, { label: 'Register' }]}
      />
      <Content>
        <InfoCard title="1. Catalog file" subheader="The URL of a catalog-info.yaml in Gitea or GitHub, or of a repository that has one at its root.">
          <div className="ssp-inline-form">
            <input
              className="ssp-control"
              placeholder="http://localhost:3000/ssp/checkout/src/branch/main/catalog-info.yaml"
              value={url}
              onChange={e => {
                setUrl(e.target.value);
                setState({ phase: 'idle' });
              }}
              onKeyDown={e => e.key === 'Enter' && url.trim() && analyse()}
              aria-label="Catalog file URL"
            />
            <Button primary disabled={!url.trim() || state.phase === 'busy'} onClick={analyse}>
              Analyse
            </Button>
          </div>
        </InfoCard>
        {state.phase === 'busy' && <Progress />}
        {state.error && <Callout tone="error" title="That did not work">{state.error}</Callout>}
        {(state.phase === 'analysed' || state.phase === 'done') && state.entities && (
          <Table<Entity>
            title={state.phase === 'done' ? 'Registered' : `2. Review: ${state.entities.length} entities in this file`}
            columns={[
              { title: 'Kind', render: e => <span className="ssp-row"><span className="ssp-entity-icon">{Icons[KIND_ICON[e.kind] ?? 'box']}</span>{e.kind}</span> },
              { title: 'Name', render: e => (state.phase === 'done' ? <Link to={entityPath(e)}>{e.metadata.name}</Link> : e.metadata.name) },
              { title: 'Namespace', render: e => e.metadata.namespace ?? 'default' },
              { title: 'Owner', render: e => shortRef((e.spec as any)?.owner) },
            ]}
            data={state.entities}
            actions={
              state.phase === 'analysed' ? (
                <Button primary icon={Icons.check} onClick={register}>
                  {state.exists ? 'Refresh' : 'Register'}
                </Button>
              ) : (
                <Button to="/ssp/catalog">Open the catalog</Button>
              )
            }
          />
        )}
        {state.phase === 'done' && <Callout tone="ok">Registered. The catalog reads the file again whenever it changes.</Callout>}
      </Content>
    </Page>
  );
};

/* ---------- Docs ---------- */

const TECHDOCS = 'backstage.io/techdocs-ref';

/** Entities with documentation (TechDocs). */
export const DocsPage = () => {
  const catalog = useApi(catalogApiRef);
  const data = useLive(async () => (await catalog.getEntities()).items.filter(e => e.metadata.annotations?.[TECHDOCS]), [catalog]);
  return (
    <Page>
      <Header title="Docs" subtitle="Documentation kept next to the code. Add a docs/ folder and the backstage.io/techdocs-ref annotation to a catalog entity." />
      <Content>
        {data.error && <ResponseErrorPanel error={data.error} />}
        <Table<Entity>
          title="Documented entities"
          isLoading={data.loading}
          options={{ search: true }}
          columns={[
            { title: 'Name', render: e => <NameCell e={e} />, sortValue: e => e.metadata.name },
            { title: 'Kind', render: e => e.kind, filter: e => e.kind },
            { title: 'Owner', render: e => <RefLink entityRef={(e.spec as any)?.owner} defaultKind="group" />, filter: e => shortRef((e.spec as any)?.owner) },
            { title: '', render: e => <Button small to={`/docs/${e.metadata.namespace ?? 'default'}/${e.kind.toLowerCase()}/${e.metadata.name}`} icon={Icons.docs}>Read</Button> },
          ]}
          data={data.value ?? []}
          emptyContent={
            <EmptyState title="No documentation yet">
              Add <code>{TECHDOCS}: dir:.</code> to an entity's annotations and an mkdocs.yml with a docs/ folder to its repository.
            </EmptyState>
          }
        />
      </Content>
    </Page>
  );
};
