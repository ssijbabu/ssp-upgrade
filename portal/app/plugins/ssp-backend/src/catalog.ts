import { coreServices, createBackendModule, LoggerService, SchedulerServiceTaskRunner } from '@backstage/backend-plugin-api';
import { ANNOTATION_LOCATION, ANNOTATION_ORIGIN_LOCATION, Entity } from '@backstage/catalog-model';
import { catalogProcessingExtensionPoint, EntityProvider, EntityProviderConnection } from '@backstage/plugin-catalog-node';
import { HubClient } from './hub';

const LOCATION = 'ssp-hub:kind-hub';

/**
 * Puts what the hub knows into the Backstage catalog (plan weeks 4 and 5):
 *
 * - each team (from clusters and applications) as a Group, `group:default/<team>`;
 * - each KubernetesCluster as a Resource of type kubernetes-cluster, owned by its team (shared and
 *   platform clusters by the platform engineers);
 * - each Application as a System owned by its team;
 * - each SSP Component as a Component of its application's System, with its type and traits.
 *
 * A team's page therefore lists its clusters and applications.
 */
export class SspEntityProvider implements EntityProvider {
  private connection?: EntityProviderConnection;

  constructor(
    private readonly hub: HubClient,
    private readonly logger: LoggerService,
    private readonly runner: SchedulerServiceTaskRunner,
    private readonly fleetRepoUrl?: string,
  ) {}

  getProviderName(): string {
    return 'ssp-hub';
  }

  async connect(connection: EntityProviderConnection): Promise<void> {
    this.connection = connection;
    await this.runner.run({ id: 'ssp-hub:refresh', fn: async () => this.refresh() });
  }

  async refresh(): Promise<void> {
    if (!this.connection) {
      return;
    }
    const [clusters, applications, components] = await Promise.all([
      this.hub.listClusters() as Promise<any[]>,
      this.hub.listApplications(),
      this.hub.listComponents(),
    ]);
    const entities = toEntities(clusters, applications, components, this.fleetRepoUrl);
    await this.connection.applyMutation({
      type: 'full',
      entities: entities.map(entity => ({ entity, locationKey: this.getProviderName() })),
    });
    this.logger.info(
      `ssp-hub: ${clusters.length} clusters, ${applications.length} applications, ${components.length} components in the catalog`,
    );
  }
}

function owner(team: string): string {
  return team === 'shared' || team === 'platform' ? 'group:default/platform-engineers' : `group:default/${team}`;
}

function base(kind: string, apiVersion = 'backstage.io/v1alpha1') {
  return {
    apiVersion,
    kind,
    metadata: {
      annotations: { [ANNOTATION_LOCATION]: `url:${LOCATION}`, [ANNOTATION_ORIGIN_LOCATION]: `url:${LOCATION}` } as Record<string, string>,
    } as any,
  };
}

/** Pure mapping from hub objects to catalog entities (tested on its own). */
export function toEntities(clusters: any[], applications: any[], components: any[], fleetRepoUrl?: string): Entity[] {
  const out: Entity[] = [];
  const teams = new Set<string>(['platform-engineers']);
  for (const c of clusters) {
    const team = c.spec?.team ?? 'platform';
    if (team !== 'shared' && team !== 'platform') teams.add(team);
    const e: any = base('Resource');
    e.metadata.name = c.metadata.name;
    e.metadata.title = c.metadata.name;
    e.metadata.description = `${c.spec?.type} cluster for ${team} in ${c.spec?.environment}`;
    e.metadata.tags = ['ssp', 'kubernetes-cluster', c.spec?.environment].filter(Boolean);
    e.metadata.annotations['ssp.io/cluster'] = c.metadata.name;
    e.metadata.annotations['ssp.io/phase'] = c.status?.phase ?? 'Pending';
    if (fleetRepoUrl) {
      e.metadata.links = [{ url: `${fleetRepoUrl}/src/branch/main/clusters/${c.metadata.name}.yaml`, title: 'Defined in fleet-np' }];
    }
    e.spec = { type: 'kubernetes-cluster', owner: owner(team), lifecycle: c.spec?.stack === 'pr' ? 'production' : 'experimental' };
    out.push(e);
  }
  for (const a of applications) {
    const team = a.spec?.owner?.team;
    if (team) teams.add(team);
    const e: any = base('System');
    e.metadata.name = a.metadata.name;
    e.metadata.description = `Application ${a.metadata.name} (namespace app-${a.metadata.name})`;
    e.metadata.tags = ['ssp', 'application'];
    e.metadata.annotations['ssp.io/application'] = a.metadata.name;
    e.metadata.annotations['ssp.io/cluster-sets'] = (a.spec?.clusterSets ?? []).join(',');
    if (fleetRepoUrl) {
      e.metadata.links = [{ url: `${fleetRepoUrl}/src/branch/main/applications/${a.metadata.name}.yaml`, title: 'Defined in fleet-np' }];
    }
    e.spec = { owner: owner(team ?? 'platform') };
    out.push(e);
  }
  const appTeams = new Map(applications.map((a: any) => [a.metadata.name, a.spec?.owner?.team ?? 'platform']));
  for (const c of components) {
    const ns: string = c.metadata.namespace ?? '';
    if (!ns.startsWith('app-')) continue;
    const app = ns.substring(4);
    const e: any = base('Component');
    e.metadata.name = `${app}-${c.metadata.name}`;
    e.metadata.title = c.metadata.name;
    e.metadata.tags = ['ssp', c.spec?.type].filter(Boolean);
    e.metadata.annotations['ssp.io/application'] = app;
    e.metadata.annotations['ssp.io/component'] = c.metadata.name;
    e.metadata.annotations['ssp.io/component-type'] = c.spec?.type ?? '';
    e.metadata.annotations['ssp.io/traits'] = (c.spec?.traits ?? []).map((t: any) => t.instanceName ?? t.name).join(',');
    e.spec = { type: 'service', lifecycle: 'experimental', owner: owner(appTeams.get(app) ?? 'platform'), system: `system:default/${app}` };
    out.push(e);
  }
  for (const t of teams) {
    const g: any = base('Group');
    g.metadata.name = t;
    g.metadata.description = t === 'platform-engineers' ? 'Platform engineers' : `Team ${t}`;
    g.spec = { type: 'team', children: [] };
    out.push(g);
  }
  return out;
}

/** Registers the provider with the catalog; refreshes every 30 seconds. */
export const catalogModuleSsp = createBackendModule({
  pluginId: 'catalog',
  moduleId: 'ssp-hub',
  register(env) {
    env.registerInit({
      deps: {
        catalog: catalogProcessingExtensionPoint,
        config: coreServices.rootConfig,
        logger: coreServices.logger,
        scheduler: coreServices.scheduler,
      },
      async init({ catalog, config, logger, scheduler }) {
        const hub = new HubClient({
          context: config.getOptionalString('ssp.kubeconfigContext'),
          impersonateUsers: false,
        });
        catalog.addEntityProvider(
          new SspEntityProvider(
            hub,
            logger,
            scheduler.createScheduledTaskRunner({ frequency: { seconds: 30 }, timeout: { seconds: 20 } }),
            config.getOptionalString('ssp.fleetRepoUrl'),
          ),
        );
      },
    });
  },
});
