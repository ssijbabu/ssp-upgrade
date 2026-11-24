// Top-level pages of modules (slot page@v1), at /ssp/<path>: Builds, Incidents, Clusters, Health,
// Production... Shown only while their module is enabled; otherwise the page says which module
// would add it.
import { useParams } from 'react-router-dom';
import { Content, EmptyState, Header, Link, Page, Progress } from '../ui';
import { useModules, useSlotViews } from './discovery';
import { ModuleView } from './ViewRenderer';

/** Paths that modules used to have as compiled pages, for the "not enabled" message. */
const KNOWN: Record<string, string> = {
  builds: 'build', incidents: 'alerts', clusters: 'clusters', health: 'clusters', production: 'production-stack',
};

export const ModulePage = () => {
  const { page = '' } = useParams();
  const { loading } = useModules();
  const view = useSlotViews('page').find(v => v.spec.path === page);
  if (!view) {
    if (loading) return <Progress />;
    return (
      <Page themeId="tool">
        <Header title="Not available" />
        <Content>
          <EmptyState title={`There is no page ${page} on this hub`}>
            {KNOWN[page] ? <>It comes with the <strong>{KNOWN[page]}</strong> module, which is not enabled. </> : null}
            Platform engineers enable modules on the <Link to="/ssp/platform">Platform</Link> page.
          </EmptyState>
        </Content>
      </Page>
    );
  }
  return (
    <Page themeId="tool">
      <Header title={view.spec.title ?? page} type={view.module} />
      <Content>
        <ModuleView view={view} ctx={{}} />
      </Content>
    </Page>
  );
};

/** Navigation entries of module pages, for the persona (nav.persona) or everyone. */
export function useModuleNav(persona: string): { to: string; text: string; icon?: string; order: number }[] {
  return useSlotViews('page')
    .filter(v => v.spec.nav && (!v.spec.nav.persona || personaMatches(v.spec.nav.persona, persona)))
    .map(v => ({ to: `/ssp/${v.spec.path}`, text: v.spec.nav!.title, icon: v.spec.nav!.icon, order: v.spec.nav!.order ?? 100 }))
    .sort((a, b) => a.order - b.order);
}

function personaMatches(wanted: string, persona: string) {
  return wanted === persona || (wanted === 'platform' && persona === 'platform-engineer');
}
