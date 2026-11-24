// SSP portal navigation (copied into the Backstage app by sync-ssp-plugins.sh). The portal's own
// navigation rail (SspNav) replaces Backstage's sidebar: the persona's pages first, then the tools,
// which are the portal's own pages too (catalog, APIs, docs, register). "View as", theme and
// settings are at the bottom of the rail. Backstage's own pages stay reachable by URL.
import { NavContentBlueprint } from '@backstage/plugin-app-react';
import { ExtraNavItem, SspNav } from '@internal/plugin-ssp';

const TOOLS: ExtraNavItem[] = [
  { title: 'Catalog', href: '/ssp/catalog', icon: 'catalog' },
  { title: 'APIs', href: '/ssp/apis', icon: 'api' },
  { title: 'Docs', href: '/ssp/docs', icon: 'docs' },
  { title: 'Register', href: '/ssp/catalog-import', icon: 'upload' },
];

export const SidebarContent = NavContentBlueprint.make({
  params: {
    component: () => <SspNav extra={TOOLS} />,
  },
});
