import https from 'node:https';
import { CustomObjectsApi, CoreV1Api, KubeConfig } from '@kubernetes/client-node';

const GROUP = 'ssp.io';
const VERSION = 'v1beta2';
/** Version of the module framework kinds (Module, ModuleDefinition, NoticeSource...). */
const MODULES_VERSION = 'v1alpha1';

export type HubOptions = {
  /** kubeconfig context for the hub; the default context when omitted. */
  context?: string;
  /** Send Impersonate-User so the hub's RBAC applies to the signed-in user (ADR-003). */
  impersonateUsers: boolean;
  /**
   * The service account (namespace/name) whose short-lived tokens the portal sends to the observer
   * API (logs, metrics). Bound to ssp-viewer: the portal reads what a viewer reads.
   */
  observerServiceAccount?: string;
};

/** The SSP controllers' HTTP service through the API server's service proxy (observer API). */
const OBSERVER_PROXY = '/api/v1/namespaces/ssp-system/services/http:ssp-controllers:http/proxy';

/** Access to the hub: reads, and the few writes non-production allows outside Git (build runs). */
export class HubClient {
  private readonly base: KubeConfig;
  private readonly observerServiceAccount?: string;
  private token?: { value: string; expires: number };

  constructor(options: HubOptions) {
    if (options.impersonateUsers) {
      // ADR-003: calls go to the hub as the signed-in user. Not built yet; refuse to start rather
      // than silently use the backend's identity.
      throw new Error('ssp.impersonateUsers is not implemented yet; set it to false');
    }
    this.base = new KubeConfig();
    this.base.loadFromDefault();
    if (options.context) {
      this.base.setCurrentContext(options.context);
    }
    this.observerServiceAccount = options.observerServiceAccount;
  }

  /** The backend's own access to the hub, for the change watches (events.ts). */
  kubeConfig(): KubeConfig {
    return this.base;
  }

  private config(_user?: string): KubeConfig {
    return this.base;
  }

  private custom(user?: string): CustomObjectsApi {
    return this.config(user).makeApiClient(CustomObjectsApi);
  }

  /** Cluster requests (the clusters module's kind); none when the module is not enabled. */
  async listClusters(user?: string): Promise<unknown[]> {
    try {
      const res: any = await this.custom(user).listClusterCustomObject({ group: 'clusters.ssp.io', version: VERSION, plural: 'kubernetesclusters' });
      return res.items ?? [];
    } catch (e: any) {
      if (e?.code === 404) return [];
      throw e;
    }
  }

  async getCluster(name: string, user?: string): Promise<unknown | undefined> {
    return this.getClusterObject('kubernetesclusters', name, user);
  }

  async listClusterTypes(user?: string): Promise<unknown[]> {
    return this.listCluster('clustertypes', user);
  }

  async listApplications(user?: string): Promise<any[]> {
    return this.listCluster('applications', user);
  }

  async getApplication(name: string, user?: string): Promise<any | undefined> {
    return this.getClusterObject('applications', name, user);
  }

  /** ReleaseBindings in every app-* namespace. */
  async listAllBindings(user?: string): Promise<any[]> {
    return this.listAll('releasebindings', user);
  }

  /** SSP Components in every app-* namespace. */
  async listComponents(user?: string): Promise<any[]> {
    return this.listAll('components', user);
  }

  /** Namespaced SSP objects of one kind in every namespace. */
  async listAll(plural: string, user?: string): Promise<any[]> {
    const res: any = await this.custom(user).listCustomObjectForAllNamespaces({ group: GROUP, version: VERSION, resourcePlural: plural });
    return res.items ?? [];
  }

  /** Namespaced SSP objects of one kind in app-<application>. */
  async listInApplication(application: string, plural: string, user?: string): Promise<any[]> {
    try {
      const res: any = await this.custom(user).listNamespacedCustomObject({ group: GROUP, version: VERSION, namespace: `app-${application}`, plural });
      return res.items ?? [];
    } catch (e: any) {
      if (e?.code === 404) {
        return [];
      }
      throw e;
    }
  }

  async getInApplication(application: string, plural: string, name: string, user?: string): Promise<any | undefined> {
    try {
      return await this.custom(user).getNamespacedCustomObject({ group: GROUP, version: VERSION, namespace: `app-${application}`, plural, name });
    } catch (e: any) {
      if (e?.code === 404) {
        return undefined;
      }
      throw e;
    }
  }

  async listPromotionPaths(user?: string): Promise<any[]> {
    return this.listCluster('promotionpaths', user);
  }

  async listEnvironments(user?: string): Promise<any[]> {
    return this.listCluster('environments', user);
  }

  /** The OCM add-ons of a cluster (in its namespace on the hub), with their conditions. */
  async listAddOns(cluster: string, user?: string): Promise<any[]> {
    try {
      const res: any = await this.custom(user).listNamespacedCustomObject({
        group: 'addon.open-cluster-management.io', version: 'v1alpha1', namespace: cluster, plural: 'managedclusteraddons',
      });
      return res.items ?? [];
    } catch (e: any) {
      if (e?.code === 404) {
        return [];
      }
      throw e;
    }
  }

  /** Every OCM add-on of every cluster. */
  async listAllAddOns(user?: string): Promise<any[]> {
    const res: any = await this.custom(user).listCustomObjectForAllNamespaces({
      group: 'addon.open-cluster-management.io', version: 'v1alpha1', resourcePlural: 'managedclusteraddons',
    });
    return res.items ?? [];
  }

  /** Cluster-scoped SSP objects of one kind (types, environments, promotion paths...). */
  async listCluster(plural: string, user?: string): Promise<any[]> {
    const res: any = await this.custom(user).listClusterCustomObject({ group: GROUP, version: VERSION, plural });
    return res.items ?? [];
  }

  private async getClusterObject(plural: string, name: string, user?: string): Promise<any | undefined> {
    try {
      return await this.custom(user).getClusterCustomObject({ group: GROUP, version: VERSION, plural, name });
    } catch (e: any) {
      if (e?.code === 404) {
        return undefined;
      }
      throw e;
    }
  }

  async listNamespaces(user?: string): Promise<string[]> {
    const res = await this.config(user).makeApiClient(CoreV1Api).listNamespace();
    return res.items.map(ns => ns.metadata?.name ?? '').filter(Boolean);
  }

  /** The commit Flux last fetched from the application's repository (GitRepository "application"). */
  async applicationRevision(application: string, user?: string): Promise<string | undefined> {
    try {
      const repo: any = await this.custom(user).getNamespacedCustomObject({
        group: 'source.toolkit.fluxcd.io', version: 'v1', namespace: `app-${application}`, plural: 'gitrepositories', name: 'application',
      });
      const rev = String(repo?.status?.artifact?.revision ?? '');
      return rev.includes(':') ? rev.substring(rev.lastIndexOf(':') + 1) : rev || undefined;
    } catch {
      return undefined;
    }
  }

  /** Starts a build of a component at a commit (as kubectl ssp build run does). */
  async createBuildRun(application: string, component: string, revision: string, user?: string): Promise<any> {
    return this.custom(user).createNamespacedCustomObject({
      group: GROUP, version: VERSION, namespace: `app-${application}`, plural: 'buildruns',
      body: {
        apiVersion: `${GROUP}/${VERSION}`,
        kind: 'BuildRun',
        metadata: { generateName: `${component}-${revision.substring(0, 7)}-`, labels: { 'ssp.io/component': component } },
        spec: { component, revision },
      },
    });
  }

  /** Warning events "Incident" on release bindings (plan week 23), every namespace or one. */
  async listIncidentEvents(namespace?: string, user?: string): Promise<any[]> {
    const core = this.config(user).makeApiClient(CoreV1Api);
    const fieldSelector = 'reason=Incident,involvedObject.kind=ReleaseBinding';
    const res = namespace
      ? await core.listNamespacedEvent({ namespace, fieldSelector })
      : await core.listEventForAllNamespaces({ fieldSelector });
    return res.items ?? [];
  }

  /**
   * A build's logs from its workflow pods on the build cluster (as kubectl ssp build logs does):
   * the hub holds the build cluster's kubeconfig.
   */
  async buildLogs(application: string, build: string, user?: string): Promise<{ pod: string; container: string; log: string }[]> {
    const run = await this.getInApplication(application, 'buildruns', build, user);
    const cluster = run?.status?.cluster;
    const workflow = run?.status?.workflow;
    if (!cluster || !workflow) {
      throw new Error(`build ${build} has not started on a build cluster`);
    }
    const secret = await this.config(user).makeApiClient(CoreV1Api).readNamespacedSecret({ name: `${cluster}-kubeconfig`, namespace: cluster });
    const value = secret.data?.value;
    if (!value) {
      throw new Error(`no kubeconfig for build cluster ${cluster}`);
    }
    const kc = new KubeConfig();
    kc.loadFromString(Buffer.from(value, 'base64').toString('utf8'));
    const core = kc.makeApiClient(CoreV1Api);
    const pods = await core.listNamespacedPod({ namespace: 'ssp-builds', labelSelector: `workflows.argoproj.io/workflow=${workflow}` });
    const out: { pod: string; container: string; log: string }[] = [];
    for (const p of pods.items) {
      const containers = [...(p.spec?.initContainers ?? []), ...(p.spec?.containers ?? [])].map(c => c.name);
      for (const container of containers) {
        let log: string;
        try {
          log = String(await core.readNamespacedPodLog({ name: p.metadata!.name!, namespace: 'ssp-builds', container, tailLines: 500 }));
        } catch (e: any) {
          log = `(no log: ${e?.body?.message ?? e?.message ?? e})`;
        }
        out.push({ pod: p.metadata!.name!, container, log });
      }
    }
    return out;
  }

  /** A short-lived token of the portal's service account (TokenRequest), cached until near expiry. */
  private async observerToken(): Promise<string> {
    if (!this.observerServiceAccount) {
      throw new Error('ssp.observer.serviceAccount is not configured');
    }
    if (this.token && this.token.expires > Date.now() + 60_000) {
      return this.token.value;
    }
    const [namespace, name] = this.observerServiceAccount.split('/');
    const res = await this.base.makeApiClient(CoreV1Api).createNamespacedServiceAccountToken({
      name, namespace, body: { spec: { audiences: [], expirationSeconds: 600 } } as any,
    });
    const value = res.status?.token;
    if (!value) {
      throw new Error('TokenRequest returned no token');
    }
    this.token = { value, expires: Date.now() + 600_000 };
    return value;
  }

  /** GET on the observer API (plan week 22) through the hub's service proxy. */
  async observer(path: string): Promise<any> {
    const token = await this.observerToken();
    const cluster = this.base.getCurrentCluster();
    if (!cluster) {
      throw new Error('no hub cluster in the kubeconfig');
    }
    const url = new URL(cluster.server.replace(/\/$/, '') + OBSERVER_PROXY + path);
    const options: https.RequestOptions = { method: 'GET', headers: { 'X-SSP-Token': token, Accept: 'application/json' } };
    await this.base.applyToHTTPSOptions(options);
    return new Promise((resolve, reject) => {
      const req = https.request(url, options, res => {
        let body = '';
        res.on('data', d => (body += d));
        res.on('end', () => {
          if ((res.statusCode ?? 500) >= 300) {
            reject(new Error(`observer ${path}: ${res.statusCode} ${body.substring(0, 300)}`));
            return;
          }
          try {
            resolve(JSON.parse(body));
          } catch {
            reject(new Error(`observer ${path}: not JSON: ${body.substring(0, 200)}`));
          }
        });
      });
      req.on('error', reject);
      req.end();
    });
  }

  /** Module objects (ADR-012). */
  async listModules(): Promise<any[]> {
    try {
      const res: any = await this.custom().listClusterCustomObject({ group: GROUP, version: MODULES_VERSION, plural: 'modules' });
      return res.items ?? [];
    } catch (e: any) {
      if (e?.code === 404) return [];
      throw e;
    }
  }

  /** NoticeSource objects: what each module wants the portal to watch (ADR-013 contract 8). */
  async listNoticeSources(): Promise<any[]> {
    try {
      const res: any = await this.custom().listClusterCustomObject({ group: GROUP, version: MODULES_VERSION, plural: 'noticesources' });
      return res.items ?? [];
    } catch (e: any) {
      if (e?.code === 404) return [];
      throw e;
    }
  }

  /** The experience ConfigMaps the module manager writes (views, forms, commands, bundle). */
  async listExperiences(): Promise<any[]> {
    const res = await this.base.makeApiClient(CoreV1Api).listNamespacedConfigMap({
      namespace: 'ssp-system', labelSelector: 'ssp.io/experience=true',
    });
    return res.items ?? [];
  }

  /** The key the portal signs user headers with (Secret ssp-portal-user-signing). */
  async userKey(): Promise<Buffer> {
    if (this.signingKey) return this.signingKey;
    const s = await this.base.makeApiClient(CoreV1Api).readNamespacedSecret({ name: 'ssp-portal-user-signing', namespace: 'ssp-system' });
    const v = s.data?.key;
    if (!v) throw new Error('Secret ssp-system/ssp-portal-user-signing has no key');
    this.signingKey = Buffer.from(Buffer.from(v, 'base64').toString('utf8'));
    return this.signingKey;
  }

  private signingKey?: Buffer;

  /**
   * A request to a module API through the hub's service proxy, with the caller's signed header.
   * Answers status, content type and body (text).
   */
  async moduleRequest(path: string, method: string, userHeader: string, body?: unknown): Promise<{ status: number; type: string; body: string }> {
    const cluster = this.base.getCurrentCluster();
    if (!cluster) throw new Error('no hub cluster in the kubeconfig');
    const url = new URL(cluster.server.replace(/\/$/, '') + path);
    const payload = body === undefined ? undefined : JSON.stringify(body);
    const options: https.RequestOptions = {
      method,
      headers: {
        'X-SSP-User': userHeader,
        Accept: 'application/json',
        ...(payload ? { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) } : {}),
      },
      timeout: 60_000,
    };
    await this.base.applyToHTTPSOptions(options);
    return new Promise((resolve, reject) => {
      const req = https.request(url, options, res => {
        const chunks: Buffer[] = [];
        res.on('data', d => chunks.push(Buffer.from(d)));
        res.on('end', () => resolve({
          status: res.statusCode ?? 502,
          type: String(res.headers['content-type'] ?? 'application/json'),
          body: Buffer.concat(chunks).toString('utf8'),
        }));
      });
      req.on('timeout', () => req.destroy(new Error('module did not answer in 60 s')));
      req.on('error', reject);
      if (payload) req.write(payload);
      req.end();
    });
  }
}
