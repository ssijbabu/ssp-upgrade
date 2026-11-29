import { createRouteRef, createSubRouteRef } from '@backstage/core-plugin-api';

export const rootRouteRef = createRouteRef({ id: 'ssp' });

export const clusterRouteRef = createSubRouteRef({
  id: 'ssp/cluster',
  parent: rootRouteRef,
  path: '/clusters/:name',
});
