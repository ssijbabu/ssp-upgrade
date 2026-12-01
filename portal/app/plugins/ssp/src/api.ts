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
    /** Module sections of the binding (ADR-013): what modules add and report. */
    specExtensions?: Record<string, any>;
    statusExtensions?: Record<string, any>;
  }[];
  builds: { name: string; revision: string; phase: string; image?: string; message?: string; started?: string; finished?: string }[];
};

/** A module as the portal's discovery document describes it (ADR-014). */
export type ModuleInfo = {
  name: string;
  version?: string;
  phase?: string;
  displayName?: string;
  description?: string;
  api?: { service: string; port: number; basePath?: string; namespace: string };
  allowCode: boolean;
  views: ModuleViewDef[];
  forms: any[];
  commands?: any;
  docs: Record<string, string>;
};

/** A Module on the hub and what the module manager did (ADR-012). */
export type ModuleStatusRow = {
  name: string;
  enabled: boolean;
  version?: string;
  observedVersion?: string;
  phase: string;
  conditions: Condition[];
  inUse: { what: string; count: number; names: string[] }[];
  planes: { control?: { ready: boolean; message?: string }; addOns?: { name: string; clusters: number; available: number }[]; platformKinds?: string[]; experience?: { views: number; forms: number } };
  permissions: string[];
};

/** A declarative view (portal.ssp.io/v1 View). */
export type ModuleViewDef = {
  apiVersion: string;
  kind: 'View';
  metadata: { name: string };
  spec: {
    slot: string;
    title?: string;
    /** Page views only: under /ssp/, with `:name` segments that become view parameters. */
    path?: string;
    /** Page views only: text under the title, `{param}` interpolated. */
    subtitle?: string;
    /** Page views only: breadcrumbs above the title, `{param}` interpolated. */
    crumbs?: { label: string; to?: string }[];
    /** Page views only: buttons in the header that link to a portal page. */
    actions?: { label: string; to: string; icon?: string }[];
    order?: number;
    when?: string;
    nav?: { title: string; icon?: string; order?: number; persona?: string };
    params?: { name: string; type: 'environment' | 'select'; options?: string[]; default?: string }[];
    data?: Record<string, { api: string; live?: { notices?: string[]; interval?: number } }>;
    layout?: any[];
  };
};

export interface SspApi {
  /** Enabled modules, their views, forms and API (ADR-014). */
  modules(): Promise<ModuleInfo[]>;
  /** A call to a module's API through the portal's proxy, as the signed-in user. */
  moduleCall<T = any>(module: string, method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown): Promise<T>;
  /** Where a module's coded bundle is served (modules with allowCode only). */
  moduleBundleUrl(module: string): Promise<string>;
  /** Every Module on the hub with its state per plane (Platform page). */
  moduleStatus(): Promise<ModuleStatusRow[]>;
  /** Enable, disable or upgrade a module: a pull request to the platform repository. */
  changeModule(module: string, change: { enabled?: boolean; version?: string }): Promise<{ pullRequest: string }>;
  /** The backend's change notices (server-sent events); 204 when it does not push them. */
  openNotices(signal: AbortSignal): Promise<Response>;
  listApplications(): Promise<Application[]>;
  getApplication(name: string): Promise<Application>;
  listRequests(): Promise<{ items: RequestStatus[]; note?: string }>;
  listComponents(application: string): Promise<ComponentReleases[]>;
  promote(application: string, component: string, from: string, to: string): Promise<{ release: string; pullRequest: string }>;
  deploy(application: string, component: string, environment: string): Promise<{ pullRequest: string }>;
  setState(application: string, component: string, environment: string, state: 'Active' | 'Undeploy'): Promise<{ pullRequest: string }>;
  /** Back to the release the environment ran before: a pull request to the application's repository. */
  rollback(application: string, component: string, environment: string): Promise<{ release: string; pullRequest: string }>;
  repository(application: string): Promise<{ name?: string; host?: string; url?: string; note?: string; definedIn?: { label: string; url?: string } }>;
  bindings(): Promise<BindingRow[]>;
  pipeline(): Promise<Pipeline>;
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

  async modules(): Promise<ModuleInfo[]> {
    return (await this.get<{ items: ModuleInfo[] }>('/modules')).items;
  }

  async moduleCall<T = any>(module: string, method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown): Promise<T> {
    const base = await this.options.discoveryApi.getBaseUrl('ssp');
    const p = path.startsWith('/') ? path : `/${path}`;
    const res = await this.options.fetchApi.fetch(`${base}/modules/${encodeURIComponent(module)}/api${p}`, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    let json: any;
    try {
      json = text ? JSON.parse(text) : undefined;
    } catch {
      json = text;
    }
    if (!res.ok) {
      throw new Error(json?.error?.message ?? json?.error ?? json?.message ?? `module ${module} answered ${res.status}`);
    }
    return json as T;
  }

  async moduleBundleUrl(module: string): Promise<string> {
    return `${await this.options.discoveryApi.getBaseUrl('ssp')}/module-bundles/${encodeURIComponent(module)}/bundle.js`;
  }

  async moduleStatus(): Promise<ModuleStatusRow[]> {
    return (await this.get<{ items: ModuleStatusRow[] }>('/modules/status')).items;
  }

  async changeModule(module: string, change: { enabled?: boolean; version?: string }) {
    return this.post<{ pullRequest: string }>(`/modules/${encodeURIComponent(module)}/change`, change);
  }

  async openNotices(signal: AbortSignal): Promise<Response> {
    const base = await this.options.discoveryApi.getBaseUrl('ssp');
    return this.options.fetchApi.fetch(`${base}/events`, { signal, headers: { Accept: 'text/event-stream' } });
  }




  async listApplications(): Promise<Application[]> {
    return (await this.get<{ items: Application[] }>('/applications')).items;
  }

  async getApplication(name: string): Promise<Application> {
    return this.get<Application>(`/applications/${encodeURIComponent(name)}`);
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



  async deploy(application: string, component: string, environment: string) {
    return this.post<{ pullRequest: string }>(`${this.component(application, component)}/deploy`, { environment });
  }

  async setState(application: string, component: string, environment: string, state: 'Active' | 'Undeploy') {
    return this.post<{ pullRequest: string }>(`${this.component(application, component)}/state`, { environment, state });
  }


  async rollback(application: string, component: string, environment: string) {
    return this.post<{ release: string; pullRequest: string }>(`${this.component(application, component)}/rollback`, { environment });
  }






  async repository(application: string) {
    return this.get<{ name: string; url?: string }>(`/applications/${encodeURIComponent(application)}/repository`);
  }


  async bindings() {
    return (await this.get<{ items: BindingRow[] }>('/bindings')).items;
  }

  async pipeline() {
    return this.get<Pipeline>('/pipeline');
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
