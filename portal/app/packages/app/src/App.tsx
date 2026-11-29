// SSP portal app.
import { useEffect } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { createApp } from '@backstage/frontend-defaults';
import {
  coreExtensionData,
  createExtension,
  createExtensionInput,
  createFrontendModule,
  PageBlueprint,
} from '@backstage/frontend-plugin-api';
import { ThemeBlueprint } from '@backstage/plugin-app-react';
import catalogPlugin from '@backstage/plugin-catalog/alpha';
import {
  convertLegacyPageExtension,
  convertLegacyPlugin,
  convertLegacyRouteRef,
} from '@backstage/core-compat-api';
import { entityRouteRef } from '@backstage/plugin-catalog-react';
import {
  AppShell,
  sspPlugin,
  SspClustersPage,
  SspDarkThemeProvider,
  SspLightThemeProvider,
} from '@internal/plugin-ssp';
import { navModule } from './modules/nav';

// The SSP plugin is written for the legacy frontend system; wrap it for this app.
const ssp = convertLegacyPlugin(sspPlugin, {
  extensions: [convertLegacyPageExtension(SspClustersPage, { path: '/ssp' })],
});

// "/" opens the persona's home page. Backstage's own pages are switched off in app-config.yaml,
// so this is the only page at "/". A <Navigate> element returned by the page loader does not
// redirect; an effect does.
const ToSspHome = () => {
  const navigate = useNavigate();
  useEffect(() => navigate('/ssp', { replace: true }), [navigate]);
  return null;
};

// Backstage's entity links (the settings page's profile, the TechDocs reader's owner) point at the
// catalog's entity page. That page is replaced by one that sends them to the portal's own entity
// page, so they work without Backstage's catalog pages (off in app-config.yaml).
const ToSspEntity = () => {
  const navigate = useNavigate();
  const { namespace = 'default', kind = '', name = '' } = useParams();
  useEffect(
    () => navigate(`/ssp/catalog/${namespace}/${kind.toLowerCase()}/${name}`, { replace: true }),
    [navigate, namespace, kind, name],
  );
  return null;
};
const catalogEntityRedirect = createFrontendModule({
  pluginId: 'catalog',
  extensions: [
    PageBlueprint.make({
      name: 'entity',
      params: {
        path: '/catalog/:namespace/:kind/:name',
        routeRef: convertLegacyRouteRef(entityRouteRef),
        loader: async () => <ToSspEntity />,
      },
    }),
  ],
});

// The portal's frame (navigation rail + page) instead of Backstage's sidebar layout.
const layout = createExtension({
  name: 'layout',
  attachTo: { id: 'app/root', input: 'children' },
  inputs: {
    nav: createExtensionInput([coreExtensionData.reactElement], { singleton: true }),
    content: createExtensionInput([coreExtensionData.reactElement], { singleton: true }),
  },
  output: [coreExtensionData.reactElement],
  factory: ({ inputs }) => [
    coreExtensionData.reactElement(
      <AppShell nav={inputs.nav.get(coreExtensionData.reactElement)}>
        {inputs.content.get(coreExtensionData.reactElement)}
      </AppShell>,
    ),
  ],
});

// The portal's light and dark themes replace Backstage's.
const lightTheme = ThemeBlueprint.make({
  name: 'light',
  params: {
    theme: { id: 'light', title: 'Light', variant: 'light', Provider: SspLightThemeProvider },
  },
});
const darkTheme = ThemeBlueprint.make({
  name: 'dark',
  params: {
    theme: { id: 'dark', title: 'Dark', variant: 'dark', Provider: SspDarkThemeProvider },
  },
});

const root = createFrontendModule({
  pluginId: 'app',
  extensions: [
    PageBlueprint.make({
      name: 'ssp-root',
      params: { path: '/', loader: async () => <ToSspHome /> },
    }),
    layout,
    lightTheme,
    darkTheme,
  ],
});

export default createApp({
  features: [catalogPlugin, catalogEntityRedirect, navModule, ssp, root],
});
