// Top-level pages of modules (slot page@v1), at /ssp/<path>: Builds, Incidents, Clusters, Health,
// Production... Shown only while their module is enabled; otherwise the page says which module
// would add it. A path may have `:name` segments (`clusters/:cluster`): the values become view
// parameters, so one view serves the page of every cluster.
import { useParams } from 'react-router-dom';
import { ModuleViewDef } from '../api';
import { Button, Content, EmptyState, Header, Icons, Link, Page, Progress } from '../ui';
import { useModules, useSlotViews } from './discovery';
import { interpolate } from './expr';
import { ModuleView } from './ViewRenderer';

/** Paths that modules used to have as compiled pages, for the "not enabled" message. */
const KNOWN: Record<string, string> = {
  builds: 'build', incidents: 'alerts', clusters: 'clusters', health: 'clusters', production: 'production-stack',
};

/** The parameters of `path` if it matches the view's path pattern, otherwise undefined. */
export function matchPath(pattern: string, path: string): Record<string, string> | undefined {
  const want = pattern.split('/').filter(Boolean);
  const got = path.split('/').filter(Boolean);
  if (want.length !== got.length) return undefined;
  const params: Record<string, string> = {};
  for (let i = 0; i < want.length; i++) {
    if (want[i].startsWith(':')) params[want[i].substring(1)] = decodeURIComponent(got[i]);
    else if (want[i] !== got[i]) return undefined;
  }
  return params;
}

/** The view for a path: exact paths win over patterns. */
function findView(views: (ModuleViewDef & { module: string })[], path: string) {
  const exact = views.find(v => v.spec.path === path);
  if (exact) return { view: exact, params: {} };
  for (const v of views) {
    const params = v.spec.path?.includes(':') ? matchPath(v.spec.path, path) : undefined;
    if (params) return { view: v, params };
  }
  return undefined;
}

export const ModulePage = () => {
  const { page = '', '*': rest = '' } = useParams();
  const path = rest ? `${page}/${rest.replace(/\/$/, '')}` : page;
  const { loading } = useModules();
  const found = findView(useSlotViews('page'), path);
  if (!found) {
    if (loading) return <Progress />;
    return (
      <Page themeId="tool">
        <Header title="Not available" />
        <Content>
          <EmptyState title={`There is no page ${path} on this hub`}>
            {KNOWN[page] ? <>It comes with the <strong>{KNOWN[page]}</strong> module, which is not enabled. </> : null}
            Platform engineers enable modules on the <Link to="/ssp/platform">Platform</Link> page.
          </EmptyState>
        </Content>
      </Page>
    );
  }
  const { view, params } = found;
  const text = (s: string) => String(interpolate(s, params) ?? '');
  return (
    <Page themeId="tool">
      <Header
        title={text(view.spec.title ?? page)}
        subtitle={view.spec.subtitle ? text(view.spec.subtitle) : undefined}
        type={view.module}
        crumbs={view.spec.crumbs?.map(c => ({ label: text(c.label), to: c.to ? text(c.to) : undefined }))}
      >
        {(view.spec.actions ?? []).map((a, i) => (
          <Button key={i} primary={i === 0} to={text(a.to)} icon={a.icon ? (Icons as any)[a.icon] : undefined}>
            {text(a.label)}
          </Button>
        ))}
      </Header>
      <Content>
        {/* The key gives each cluster its own state when moving between pages of one view. */}
        <ModuleView key={path} view={view} ctx={params} />
      </Content>
    </Page>
  );
};

/** Navigation entries of module pages, for the persona (nav.persona) or everyone. */
export function useModuleNav(persona: string): { to: string; text: string; icon?: string; order: number }[] {
  return useSlotViews('page')
    .filter(v => v.spec.nav && !v.spec.path?.includes(':') && (!v.spec.nav.persona || personaMatches(v.spec.nav.persona, persona)))
    .map(v => ({ to: `/ssp/${v.spec.path}`, text: v.spec.nav!.title, icon: v.spec.nav!.icon, order: v.spec.nav!.order ?? 100 }))
    .sort((a, b) => a.order - b.order);
}

function personaMatches(wanted: string, persona: string) {
  return wanted === persona || (wanted === 'platform' && persona === 'platform-engineer');
}
