import {
  createApiFactory,
  createPlugin,
  createRoutableExtension,
  discoveryApiRef,
  fetchApiRef,
} from '@backstage/core-plugin-api';
import { rootRouteRef } from './routes';
import { SspClient, sspApiRef } from './api';

export const sspPlugin = createPlugin({
  id: 'ssp',
  routes: { root: rootRouteRef },
  apis: [
    createApiFactory({
      api: sspApiRef,
      deps: { discoveryApi: discoveryApiRef, fetchApi: fetchApiRef },
      factory: ({ discoveryApi, fetchApi }) => new SspClient({ discoveryApi, fetchApi }),
    }),
  ],
});

/** Mount at /ssp: the persona home page, applications, platform, clusters, production and more. */
export const SspClustersPage = sspPlugin.provide(
  createRoutableExtension({
    name: 'SspClustersPage',
    component: () => import('./components/SspRouter').then(m => m.SspRouter),
    mountPoint: rootRouteRef,
  }),
);
