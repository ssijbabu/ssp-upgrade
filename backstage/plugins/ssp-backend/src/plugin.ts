import { coreServices, createBackendPlugin } from '@backstage/backend-plugin-api';
import { createRouter } from './router';
import { HubClient } from './hub';
import { giteaFromConfig } from './scaffolder';
import { GitWatcher, HUB_WATCHES, KubeWatcher, NoticeBus, PRODUCTION_WATCHES } from './events';

/** Reads SSP objects (cluster requests and types) from the hub for the SSP frontend plugin. */
export const sspPlugin = createBackendPlugin({
  pluginId: 'ssp',
  register(env) {
    env.registerInit({
      deps: {
        httpRouter: coreServices.httpRouter,
        httpAuth: coreServices.httpAuth,
        userInfo: coreServices.userInfo,
        logger: coreServices.logger,
        config: coreServices.rootConfig,
        lifecycle: coreServices.lifecycle,
      },
      async init({ httpRouter, httpAuth, userInfo, logger, config, lifecycle }) {
        const hub = new HubClient({
          context: config.getOptionalString('ssp.kubeconfigContext'),
          impersonateUsers: config.getOptionalBoolean('ssp.impersonateUsers') ?? false,
          observerServiceAccount: config.getOptionalString('ssp.observer.serviceAccount'),
        });
        const gitea = config.has('ssp.gitea.baseUrl') ? giteaFromConfig(config) : undefined;
        const productionContext = config.getOptionalString('ssp.production.kubeconfigContext');
        const production = productionContext
          ? new HubClient({ context: productionContext, impersonateUsers: false })
          : undefined;
        // Change notices for open pages (ssp.events.enabled: false turns them off; pages then poll).
        const notices = config.getOptionalBoolean('ssp.events.enabled') === false ? undefined : new NoticeBus();
        if (notices) {
          const watchers = [
            new KubeWatcher(hub.kubeConfig(), 'hub', HUB_WATCHES, notices, logger),
            ...(production ? [new KubeWatcher(production.kubeConfig(), 'production', PRODUCTION_WATCHES, notices, logger)] : []),
            ...(gitea ? [new GitWatcher(gitea, notices, logger)] : []),
          ];
          lifecycle.addStartupHook(() => watchers.forEach(w => w.start()));
          lifecycle.addShutdownHook(() => watchers.forEach(w => w.stop()));
        }
        httpRouter.use(await createRouter({ hub, httpAuth, userInfo, logger, gitea, production, notices }));
        httpRouter.addAuthPolicy({ path: '/health', allow: 'unauthenticated' });
      },
    });
  },
});
