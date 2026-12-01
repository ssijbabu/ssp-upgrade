import { coreServices, createBackendPlugin } from '@backstage/backend-plugin-api';
import { createRouter } from './router';
import { HubClient } from './hub';
import { GitClient } from './git';
import { GitWatcher, HUB_WATCHES, KubeWatcher, NoticeBus, noticeSourceWatches, PRODUCTION_WATCHES } from './events';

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
        });
        // The Git hosts through their provider modules (ADR-015); the stack's folder in fleet.
        const git = new GitClient(hub, config.getOptionalString('ssp.stack') ?? 'np', process.env.SSP_MODULES_DIRECT === 'true');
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
            new GitWatcher(git, notices, logger),
          ];
          // Modules say what to watch for them (NoticeSource); new modules are picked up within a minute.
          const hubWatcher = watchers[0] as KubeWatcher;
          const addModuleWatches = async () => {
            try {
              noticeSourceWatches(await hub.listNoticeSources()).forEach(w => hubWatcher.add(w));
            } catch (e: any) {
              logger.debug(`ssp events: notice sources not read: ${e?.message ?? e}`);
            }
          };
          let timer: ReturnType<typeof setInterval> | undefined;
          lifecycle.addStartupHook(() => {
            watchers.forEach(w => w.start());
            void addModuleWatches();
            timer = setInterval(() => void addModuleWatches(), 60_000);
          });
          lifecycle.addShutdownHook(() => {
            if (timer) clearInterval(timer);
            watchers.forEach(w => w.stop());
          });
        }
        httpRouter.use(await createRouter({ hub, httpAuth, userInfo, logger, git, production, notices }));
        httpRouter.addAuthPolicy({ path: '/health', allow: 'unauthenticated' });
        httpRouter.addAuthPolicy({ path: '/module-bundles', allow: 'unauthenticated' });
      },
    });
  },
});
