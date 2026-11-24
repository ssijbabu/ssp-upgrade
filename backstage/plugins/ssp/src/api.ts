import {
  createApiRef,
  DiscoveryApi,
  FetchApi,
} from '@backstage/core-plugin-api';

export type Condition = {
  type: string;
  status: string;
  reason?: string;
  message?: string;
  lastTransitionTime?: string;
};

/** A KubernetesCluster as the hub returns it (ssp.io/v1alpha1). */
export type KubernetesCluster = {
  metadata: { name: string; creationTimestamp?: string };
  spec: {
    type: string;
    team: string;
    environment: string;
    stack: string;
    size: string;
    version: string;
  };
  status?: {
    phase?: string;
    message?: string;
    kubernetesVersion?: string;
    clusterRef?: { name: string; namespace: string };
    controlPlane?: { desired?: number; ready?: number };
    workers?: { desired?: number; ready?: number };
    conditions?: Condition[];
  };
};

/** An OCM add-on of a cluster (ManagedClusterAddOn). */
export type AddOn = {
  metadata: { name: string };
  status?: { conditions?: Condition[] };
};

/** An Application as the hub returns it (ssp.io/v1alpha1). */
export type Application = {
  metadata: { name: string; creationTimestamp?: string; deletionTimestamp?: string };
  spec: { owner: { team: string; groups?: string[] }; type: string; clusterSets?: string[] };
  status?: {
    namespace?: string;
    boundClusterSets?: string[];
    clusters?: string[];
    conditions?: Condition[];
  };
};

/** Where a cluster or application request is, from pull request to Ready. */
export type RequestStatus = {
  kind: 'cluster' | 'application';
  name: string;
  stage: string;
  message?: string;
  pullRequest?: { number: number; url: string; user: string; title: string };
};

/** One component with its releases and bindings (plan week 7). */
export type ComponentReleases = {
  component: { metadata: { name: string }; spec: { type: string; traits?: { name: string; instanceName?: string }[] }; status?: { latestRelease?: string; conditions?: Condition[] } };
  releases: { name: string; created?: string; image?: string; sourceCommit?: string; latest: boolean }[];
  bindings: {
    name: string;
    environment: string;
    release?: string;
    follows: boolean;
    state: string;
    ready?: Condition;
    clusters: { name: string; state?: string; applied?: boolean; available?: boolean; message?: string }[];
    overrides: { field: string; releaseDefault?: unknown; binding: unknown }[];
    /** Addresses per endpoint and visibility (plan week 17). */
    endpoints: { name: string; visibility: string; type?: string; url: string }[];
    /** Traffic split (plan week 18). */
    traffic?: { canaryRelease?: string; canaryWeight?: number };
    /** A merged release waiting (change window, rebuild). */
    pendingRelease?: string;
    /** Release line (plan week 21). */
    line?: string;
    adopted?: boolean;
    /** Resolved dependencies (plan week 19). */
    connections: { application?: string; component?: string; endpoint?: string; state?: string; url?: string; envName?: string; message?: string }[];
    history: { release: string; since: string }[];
  }[];
  builds: { name: string; revision: string; phase: string; image?: string; message?: string; started?: string; finished?: string }[];
};

export interface SspApi {
  /** The backend's change notices (server-sent events); 204 when it does not push them. */
  openNotices(signal: AbortSignal): Promise<Response>;
  listClusters(): Promise<KubernetesCluster[]>;
  listClusterTypes(): Promise<any[]>;
  production(): Promise<ProductionView>;
  getCluster(name: string): Promise<KubernetesCluster>;
  listAddOns(cluster: string): Promise<AddOn[]>;
  listApplications(): Promise<Application[]>;
  getApplication(name: string): Promise<Application>;
  listRequests(): Promise<{ items: RequestStatus[]; note?: string }>;
  listComponents(application: string): Promise<ComponentReleases[]>;
  promote(application: string, component: string, from: string, to: string): Promise<{ release: string; pullRequest: string }>;
  build(application: string, component: string, revision?: string): Promise<{ name: string; revision: string }>;
  buildLogs(application: string, build: string): Promise<{ pod: string; container: string; log: string }[]>;
  deploy(application: string, component: string, environment: string): Promise<{ pullRequest: string }>;
  setState(application: string, component: string, environment: string, state: 'Active' | 'Undeploy'): Promise<{ pullRequest: string }>;
  exportRelease(application: string, component: string, release: string, from: string, to: string): Promise<{ pullRequest: string }>;
  /** Back to the release the environment ran before: a pull request (releases-pr for production). */
  rollback(application: string, component: string, environment: string): Promise<{ release: string; pullRequest: string }>;
  logs(application: string, component: string, q: { environment?: string; since?: string; limit?: number }): Promise<LogLine[]>;
  metrics(application: string, component: string, environment?: string): Promise<Usage[]>;
  alerts(application: string, component: string, environment?: string): Promise<AlertRule[]>;
  incidents(application?: string): Promise<Incident[]>;
  resources(application: string): Promise<ManagedResource[]>;
  repository(application: string): Promise<{ name: string; url?: string }>;
  builds(limit?: number): Promise<BuildRow[]>;
  bindings(): Promise<BindingRow[]>;
  pipeline(): Promise<Pipeline>;
  addOns(): Promise<AddOnRow[]>;
  platform(): Promise<PlatformKind[]>;
  platformObjects(kind: string): Promise<{ kind: PlatformKind; items: any[] }>;
  pullRequests(repos: string[]): Promise<{ items: (PullRequestRow & { repo: string })[]; note?: string }>;
}

export type LogLine = { time: string; cluster: string; environment: string; pod: string; line: string };
/** An alert rule of a component in one environment and its state on the stack's Prometheus. */
export type AlertRule = {
  name: string; environment: string; expr: string; forSeconds?: number | null; severity?: string | null; summary?: string | null;
  /** inactive, pending or firing. */
  state: string; health?: string | null; lastError?: string | null; activeAt?: string | null; value?: string | null;
};
export type Usage = { cluster: string; cpu?: number | null; memoryBytes?: number | null };
export type Incident = { application: string; binding: string; alert: string; severity: string; summary: string; count: number; firstSeen?: string; lastSeen?: string };
export type ManagedResource = {
  name: string; type: string; environment: string; parameters: Record<string, unknown>; ready: boolean; message: string;
  outputs: Record<string, string>; clusters: { name: string; state: string }[];
};
export type BuildRow = { application: string; name: string; component: string; revision: string; phase: string; message?: string; started?: string; finished?: string };
export type BindingRow = ProductionRow & { environment: string; binding: string };
export type Pipeline = { environments: { name: string; production: boolean; stack?: string }[]; paths: { name: string; source: string; targets: string[]; export?: boolean }[] };
export type AddOnRow = { cluster: string; name: string; available: boolean; degraded: boolean; message: string };
export type PlatformKind = { key: string; kind: string; plural: string; title: string; repo: string; template: string; description: string; count?: number; repoUrl?: string };
export type PullRequestRow = { number: number; title: string; url: string; user: string; files: string[]; createdAt: string };

export const sspApiRef = createApiRef<SspApi>({ id: 'plugin.ssp.service' });

export class SspClient implements SspApi {
  constructor(
    private readonly options: { discoveryApi: DiscoveryApi; fetchApi: FetchApi },
  ) {}

  private async get<T>(path: string): Promise<T> {
    const base = await this.options.discoveryApi.getBaseUrl('ssp');
    const res = await this.options.fetchApi.fetch(`${base}${path}`);
    if (!res.ok) {
      throw new Error(`SSP backend returned ${res.status} for ${path}`);
    }
    return (await res.json()) as T;
  }

  async openNotices(signal: AbortSignal): Promise<Response> {
    const base = await this.options.discoveryApi.getBaseUrl('ssp');
    return this.options.fetchApi.fetch(`${base}/events`, { signal, headers: { Accept: 'text/event-stream' } });
  }

  async listClusters(): Promise<KubernetesCluster[]> {
    return (await this.get<{ items: KubernetesCluster[] }>('/clusters')).items;
  }

  async getCluster(name: string): Promise<KubernetesCluster> {
    return this.get<KubernetesCluster>(`/clusters/${encodeURIComponent(name)}`);
  }

  async listAddOns(cluster: string): Promise<AddOn[]> {
    return (await this.get<{ items: AddOn[] }>(`/clusters/${encodeURIComponent(cluster)}/addons`)).items;
  }

  async listApplications(): Promise<Application[]> {
    return (await this.get<{ items: Application[] }>('/applications')).items;
  }

  async getApplication(name: string): Promise<Application> {
    return this.get<Application>(`/applications/${encodeURIComponent(name)}`);
  }

  /** GET that reports the backend's error message (observer, build logs). */
  private async getOrError<T>(path: string): Promise<T> {
    const base = await this.options.discoveryApi.getBaseUrl('ssp');
    const res = await this.options.fetchApi.fetch(`${base}${path}`);
    const body = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error(body.error?.message ?? body.error ?? `SSP backend returned ${res.status} for ${path}`);
    }
    return body as T;
  }

  private async post<T>(path: string, data: unknown): Promise<T> {
    const base = await this.options.discoveryApi.getBaseUrl('ssp');
    const res = await this.options.fetchApi.fetch(`${base}${path}`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data),
    });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error(body.error?.message ?? body.error ?? `request failed (${res.status})`);
    }
    return body as T;
  }

  private component(application: string, component: string): string {
    return `/applications/${encodeURIComponent(application)}/components/${encodeURIComponent(component)}`;
  }

  async promote(application: string, component: string, from: string, to: string) {
    return this.post<{ release: string; pullRequest: string }>(`${this.component(application, component)}/promote`, { from, to });
  }

  async build(application: string, component: string, revision?: string) {
    return this.post<{ name: string; revision: string }>(`${this.component(application, component)}/builds`, { revision });
  }

  async buildLogs(application: string, build: string) {
    return (await this.getOrError<{ items: { pod: string; container: string; log: string }[] }>(
      `/applications/${encodeURIComponent(application)}/builds/${encodeURIComponent(build)}/logs`)).items;
  }

  async deploy(application: string, component: string, environment: string) {
    return this.post<{ pullRequest: string }>(`${this.component(application, component)}/deploy`, { environment });
  }

  async setState(application: string, component: string, environment: string, state: 'Active' | 'Undeploy') {
    return this.post<{ pullRequest: string }>(`${this.component(application, component)}/state`, { environment, state });
  }

  async exportRelease(application: string, component: string, release: string, from: string, to: string) {
    return this.post<{ pullRequest: string }>(`${this.component(application, component)}/export`, { release, from, to });
  }

  async rollback(application: string, component: string, environment: string) {
    return this.post<{ release: string; pullRequest: string }>(`${this.component(application, component)}/rollback`, { environment });
  }

  async logs(application: string, component: string, q: { environment?: string; since?: string; limit?: number }) {
    const p = new URLSearchParams();
    if (q.environment) p.set('environment', q.environment);
    if (q.since) p.set('since', q.since);
    if (q.limit) p.set('limit', String(q.limit));
    return (await this.getOrError<{ items: LogLine[] }>(`${this.component(application, component)}/logs?${p}`)).items;
  }

  async alerts(application: string, component: string, environment?: string) {
    const p = environment ? `?environment=${encodeURIComponent(environment)}` : '';
    return (await this.getOrError<{ items: AlertRule[] }>(`${this.component(application, component)}/alerts${p}`)).items;
  }

  async metrics(application: string, component: string, environment?: string) {
    const p = environment ? `?environment=${encodeURIComponent(environment)}` : '';
    return (await this.getOrError<{ items: Usage[] }>(`${this.component(application, component)}/metrics${p}`)).items;
  }

  async incidents(application?: string) {
    const p = application ? `?application=${encodeURIComponent(application)}` : '';
    return (await this.get<{ items: Incident[] }>(`/incidents${p}`)).items;
  }

  async resources(application: string) {
    return (await this.get<{ items: ManagedResource[] }>(`/applications/${encodeURIComponent(application)}/resources`)).items;
  }

  async repository(application: string) {
    return this.get<{ name: string; url?: string }>(`/applications/${encodeURIComponent(application)}/repository`);
  }

  async builds(limit = 20) {
    return (await this.get<{ items: BuildRow[] }>(`/builds?limit=${limit}`)).items;
  }

  async bindings() {
    return (await this.get<{ items: BindingRow[] }>('/bindings')).items;
  }

  async pipeline() {
    return this.get<Pipeline>('/pipeline');
  }

  async addOns() {
    return (await this.get<{ items: AddOnRow[] }>('/addons')).items;
  }

  async platform() {
    return (await this.get<{ items: PlatformKind[] }>('/platform')).items;
  }

  async platformObjects(kind: string) {
    return this.get<{ kind: PlatformKind; items: any[] }>(`/platform/${encodeURIComponent(kind)}`);
  }

  async pullRequests(repos: string[]) {
    return this.get<{ items: (PullRequestRow & { repo: string })[]; note?: string }>(`/pull-requests?repos=${repos.map(encodeURIComponent).join(',')}`);
  }

  async listComponents(application: string): Promise<ComponentReleases[]> {
    return (await this.get<{ items: ComponentReleases[] }>(`/applications/${encodeURIComponent(application)}/components`)).items;
  }

  async listRequests(): Promise<{ items: RequestStatus[]; note?: string }> {
    return this.get<{ items: RequestStatus[]; note?: string }>('/requests');
  }

  async listClusterTypes(): Promise<any[]> {
    return (await this.get<{ items: any[] }>('/cluster-types')).items;
  }

  async production(): Promise<ProductionView> {
    return this.get<ProductionView>('/production');
  }
}

/** Production (read-only, plan week 12). */
export type ProductionRow = {
  application: string;
  component: string;
  release?: string;
  pendingRelease?: string;
  state: string;
  message: string;
  rebuiltImage?: string;
  reproducible?: boolean;
  clusters: { name: string; state: string }[];
  /** The release it ran before the current one, the target of a rollback. */
  previousRelease?: string;
  /** The production environment (pr). */
  environment?: string;
  endpoints?: ComponentReleases['bindings'][number]['endpoints'];
  connections?: ComponentReleases['bindings'][number]['connections'];
};

export type ProductionView = {
  items: ProductionRow[];
  pullRequests: { number: number; title: string; url: string; user: string }[];
  note?: string;
};
