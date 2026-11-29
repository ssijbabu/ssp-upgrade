import express from 'express';
import Router from 'express-promise-router';
import { HttpAuthService, LoggerService, UserInfoService } from '@backstage/backend-plugin-api';
import { InputError, NotFoundError } from '@backstage/errors';
import { HubClient } from './hub';
import { GiteaClient } from './gitea';
import { requestStatus } from './requests';
import { componentsWithReleases } from './components';
import { pin, promotable, repoName } from './promotion';
import { bindingRows } from './production';
import { clean, PLATFORM_KINDS, platformKind } from './platform';
import { bindingPath, newBinding, pipeline, withState } from './deploy';
import { currentRelease, previousRelease, rollbackBody } from './rollback';
import { NoticeBus, streamNotices } from './events';
import { directUrl, discovery, ModuleInfo, proxyPath, signUser } from './modules';

/** user:default/jane -> jane; group:default/sg-sre -> sg-sre (the names hub RBAC knows). */
function userName(ref: string): string {
  return ref.replace(/^[^:]+:(default\/)?/, '');
}

function groupNames(refs: string[]): string[] {
  return refs.filter(r => r.startsWith('group:')).map(userName);
}

export type RouterOptions = {
  hub: HubClient;
  httpAuth: HttpAuthService;
  userInfo: UserInfoService;
  logger: LoggerService;
  /** The Git host, for requests and every change the portal proposes; absent when not configured. */
  gitea?: GiteaClient;
  /** The production hub (read-only view, plan week 12); absent when not configured. */
  production?: HubClient;
  /** Change notices from the hubs and Git, pushed to open pages; absent: pages only poll. */
  notices?: NoticeBus;
};

const NAME = /^[a-z0-9]([-a-z0-9]*[a-z0-9])?$/;

function name(value: unknown, what: string): string {
  const s = String(value ?? '');
  if (!NAME.test(s) || s.length > 63) {
    throw new InputError(`invalid ${what}: ${s}`);
  }
  return s;
}


export async function createRouter(options: RouterOptions): Promise<express.Router> {
  const { hub, httpAuth, userInfo, logger, gitea, production, notices } = options;
  const router = Router();
  router.use(express.json());

  /** The signed-in user's entity ref, used for impersonation when enabled. */
  async function caller(req: express.Request): Promise<string | undefined> {
    const credentials = await httpAuth.credentials(req, { allow: ['user'] });
    const info = await userInfo.getUserInfo(credentials);
    return info.userEntityRef;
  }

  function requireGitea(): GiteaClient {
    if (!gitea) {
      throw new InputError('ssp.gitea is not configured: the portal cannot open pull requests');
    }
    return gitea;
  }

  /** The application's repository name in the Git host (from Application.spec.repository). */
  async function appRepo(app: string, user?: string): Promise<string> {
    const a = await hub.getApplication(app, user);
    const url = a?.spec?.repository?.url;
    if (!a || !url) {
      throw new NotFoundError(`application ${app} has no repository`);
    }
    return repoName(url);
  }

  router.get('/health', (_req, res) => {
    res.json({ status: 'ok' });
  });

  /**
   * Change notices as Server-Sent Events, for signed-in users only. A notice names what changed
   * (kind, namespace, name); pages read the object again through the routes below.
   */
  router.get('/events', async (req, res) => {
    await caller(req);
    if (!notices) {
      res.status(204).end();
      return;
    }
    streamNotices(notices, req, res);
  });

  // ---- Clusters (platform engineers; teams see theirs) -------------------------------------------






  router.get('/namespaces', async (req, res) => {
    res.json({ items: await hub.listNamespaces(await caller(req)) });
  });

  // ---- Applications and components ---------------------------------------------------------------

  router.get('/applications', async (req, res) => {
    res.json({ items: await hub.listApplications(await caller(req)) });
  });

  router.get('/applications/:name', async (req, res) => {
    const app = await hub.getApplication(req.params.name, await caller(req));
    if (!app) {
      throw new NotFoundError(`application ${req.params.name} not found`);
    }
    res.json(app);
  });

  /** An application's components, each with its releases (newest first), bindings and builds. */
  router.get('/applications/:name/components', async (req, res) => {
    const user = await caller(req);
    const app = req.params.name;
    const [components, releases, bindings] = await Promise.all([
      hub.listInApplication(app, 'components', user),
      hub.listInApplication(app, 'componentreleases', user),
      hub.listInApplication(app, 'releasebindings', user),
    ]);
    // Builds are the build module's (its API through the module proxy).
    res.json({ items: componentsWithReleases(components, releases, bindings) });
  });


  /** Where an application's source lives, for links. */
  router.get('/applications/:name/repository', async (req, res) => {
    // None is an answer, not an error: production applications have no repository of their own
    // (their releases arrive through releases-pr).
    const a = await hub.getApplication(req.params.name, await caller(req));
    const url = a?.spec?.repository?.url;
    if (!url) {
      res.json({});
      return;
    }
    const repo = repoName(url);
    res.json({ name: repo, url: gitea?.repoUrl(repo) });
  });

  // ---- Build ---------------------------------------------------------------------------------------




  // ---- Deploy --------------------------------------------------------------------------------------

  /** Every release binding of the non-production stack as a row (dashboards). */
  router.get('/bindings', async (req, res) => {
    res.json({ items: bindingRows(await hub.listAllBindings(await caller(req))) });
  });

  /** The environments and the promotion paths between them (the deployment pipeline). */
  router.get('/pipeline', async (req, res) => {
    const user = await caller(req);
    const [envs, paths, prodEnvs] = await Promise.all([
      hub.listEnvironments(user),
      hub.listPromotionPaths(user),
      production ? production.listEnvironments(user).catch(() => []) : Promise.resolve([]),
    ]);
    res.json(pipeline(envs, paths, prodEnvs));
  });

  /** Deploy to a first environment: a pull request adding a binding that follows the latest release. */
  router.post('/applications/:name/components/:component/deploy', async (req, res) => {
    const user = await caller(req);
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    const env = name(req.body?.environment, 'environment');
    const g = requireGitea();
    const repo = await appRepo(app, user);
    const path = bindingPath(component, env);
    if (await g.fileContent(repo, path)) {
      res.status(409).json({ error: `${component} already has a binding for ${env} (${path})` });
      return;
    }
    const pr = await g.pullRequest({
      repo, branch: `deploy/${component}-${env}`,
      files: [{ path, content: newBinding(component, env) }],
      title: `Deploy ${component} to ${env}`,
      body: `Adds a release binding: ${env} follows ${component}'s latest release. Opened from Backstage.`,
    });
    res.json({ pullRequest: pr.url });
  });

  /** Undeploy or redeploy: a pull request setting the binding's spec.state. */
  router.post('/applications/:name/components/:component/state', async (req, res) => {
    const user = await caller(req);
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    const env = name(req.body?.environment, 'environment');
    const state = req.body?.state === 'Undeploy' ? 'Undeploy' : 'Active';
    const g = requireGitea();
    const repo = await appRepo(app, user);
    const path = bindingPath(component, env);
    const pr = await g.pullRequest({
      repo, branch: `${state === 'Undeploy' ? 'undeploy' : 'redeploy'}/${component}-${env}`,
      files: [{ path, content: existing => withState(existing, component, env, state) }],
      title: `${state === 'Undeploy' ? 'Undeploy' : 'Redeploy'} ${component} in ${env}`,
      body: `Sets the ${env} binding of ${component} to ${state}. Opened from Backstage.`,
    });
    res.json({ pullRequest: pr.url });
  });

  /** Promote: a pull request to the application's repository pinning the release healthy in "from". */
  router.post('/applications/:name/components/:component/promote', async (req, res) => {
    const user = await caller(req);
    const { name: app, component } = req.params;
    const from = String(req.body?.from ?? 'dv');
    const to = String(req.body?.to ?? 'te');
    const g = requireGitea();
    const repo = await appRepo(app, user);
    const [paths, bindings] = await Promise.all([hub.listPromotionPaths(user), hub.listInApplication(app, 'releasebindings', user)]);
    const p = promotable(paths, bindings, component, from, to);
    if (p.error || !p.release) {
      res.status(409).json({ error: p.error });
      return;
    }
    const target = bindings.find(b => b.spec?.environment === to && (b.spec?.component === component || String(b.status?.release ?? '').startsWith(`${component}-`)));
    if (target && (target.spec?.release === p.release || (!target.spec?.release && target.status?.release === p.release))) {
      res.status(409).json({ error: `${to} already runs ${p.release}` });
      return;
    }
    const path = bindingPath(component, to);
    const pr = await g.pullRequest({
      repo, branch: `promote/${component}-${to}-${p.release}`,
      files: [{ path, content: existing => pin(existing, component, to, p.release!) }],
      title: `Promote ${component} ${p.release} to ${to}`,
      body: `Promotes ${component} to ${to} with release ${p.release}, which is Ready in ${from}. Opened from Backstage.`,
    });
    logger.info(`promotion of ${app}/${component} to ${to}: pull request ${pr.url}`);
    res.json({ release: p.release, pullRequest: pr.url });
  });


  /**
   * Rollback: back to the release the environment ran before (its binding's status.history), as a
   * pull request to the application's repository. Production rollbacks are the production-stack
   * module's (its API, through the module proxy).
   */
  router.post('/applications/:name/components/:component/rollback', async (req, res) => {
    const user = await caller(req);
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    const env = name(req.body?.environment, 'environment');
    const g = requireGitea();
    const ofComponent = (b: any) => b.spec?.environment === env && (b.spec?.component === component || String(currentRelease(b) ?? '').startsWith(`${component}-`));
    const binding = (await hub.listInApplication(app, 'releasebindings', user)).find(ofComponent);
    if (!binding) {
      throw new NotFoundError(`${component} is not deployed in ${env}`);
    }
    const prev = previousRelease(binding);
    if (!prev) {
      res.status(409).json({ error: `${env} has no earlier release of ${component} to roll back to` });
      return;
    }
    const from = currentRelease(binding);
    const body = rollbackBody({ component, environment: env, from, to: prev.release, since: prev.since, production: false, follows: !binding.spec?.release });
    const title = `Roll back ${component} in ${env} to ${prev.release}`;
    if (!(await hub.getInApplication(app, 'componentreleases', prev.release, user))) {
      res.status(409).json({ error: `release ${prev.release} no longer exists in app-${app}` });
      return;
    }
    const repo = await appRepo(app, user);
    const pr = await g.pullRequest({
      repo, branch: `rollback/${component}-${env}-${prev.release}`, title, body,
      files: [{ path: bindingPath(component, env), content: existing => pin(existing, component, env, prev.release) }],
    });
    logger.info(`rollback of ${app}/${component} in ${env} to ${prev.release}: pull request ${pr.url}`);
    res.json({ release: prev.release, pullRequest: pr.url });
  });

  // ---- Modules (ADR-014): discovery, the module API proxy, coded bundles ---------------------------

  async function modulesNow(): Promise<ModuleInfo[]> {
    const [modules, experiences] = await Promise.all([hub.listModules(), hub.listExperiences()]);
    return discovery(modules, experiences);
  }

  /** Which modules are enabled, with their views, forms, commands and API (the portal loads it). */
  router.get('/modules', async (req, res) => {
    await caller(req);
    res.json({ items: await modulesNow() });
  });

  /**
   * Requests to a module's API, as the signed-in user: the module checks access itself
   * (SubjectAccessReview with the user and groups from the signed header).
   */
  router.all('/modules/:module/api/*', async (req, res) => {
    const credentials = await httpAuth.credentials(req, { allow: ['user'] });
    const info = await userInfo.getUserInfo(credentials);
    const m = (await modulesNow()).find(x => x.name === name(req.params.module, 'module'));
    if (!m || !m.api) {
      throw new NotFoundError(`module ${req.params.module} is not enabled or has no API`);
    }
    if (!['GET', 'POST', 'PUT', 'DELETE'].includes(req.method)) {
      throw new InputError(`method ${req.method} is not allowed`);
    }
    const rest = String((req.params as any)[0] ?? '');
    const query = new URLSearchParams(req.query as Record<string, string>).toString();
    const header = signUser(await hub.userKey(), userName(info.userEntityRef), groupNames(info.ownershipEntityRefs));
    // In the hub (SSP_MODULES_DIRECT): the module's service, which admits the portal's namespace;
    // outside it: through the API server's service proxy.
    const target = process.env.SSP_MODULES_DIRECT === 'true' ? directUrl(m.api, rest, query) : proxyPath(m.api, rest, query);
    const out = await hub.moduleRequest(target, req.method, header, req.method === 'GET' ? undefined : req.body ?? {});
    res.status(out.status).type(out.type).send(out.body);
  });

  /** Every Module on the hub with its state per plane: the Platform page's Modules section. */
  router.get('/modules/status', async (req, res) => {
    await caller(req);
    const items = (await hub.listModules()).map((m: any) => ({
      name: m.metadata.name,
      enabled: m.spec?.enabled !== false,
      version: m.spec?.source?.version,
      observedVersion: m.status?.observedVersion,
      phase: m.status?.phase ?? 'Pending',
      conditions: m.status?.conditions ?? [],
      inUse: m.status?.inUse ?? [],
      planes: m.status?.planes ?? {},
      permissions: m.status?.permissions ?? [],
    }));
    res.json({ items });
  });

  /**
   * Enable, disable or upgrade a module: a pull request to modules/<name>.yaml in the platform
   * repository, which a platform engineer merges (ADR-012). Nothing changes on the hub directly.
   */
  router.post('/modules/:module/change', async (req, res) => {
    await caller(req);
    const module = name(req.params.module, 'module');
    const g = requireGitea();
    const enabled = req.body?.enabled;
    const version = req.body?.version;
    if (enabled === undefined && !version) {
      throw new InputError('give enabled or version');
    }
    if (version && !/^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$/.test(String(version))) {
      throw new InputError(`invalid version ${version}`);
    }
    const path = `modules/${module}.yaml`;
    const what = version ? `Upgrade module ${module} to ${version}` : `${enabled ? 'Enable' : 'Disable'} module ${module}`;
    const pr = await g.pullRequest({
      repo: 'platform',
      branch: `module/${module}-${version ?? (enabled ? 'enable' : 'disable')}`,
      title: what,
      body: `${what}. The module manager applies it after the merge; removal waits until nothing uses the module.`,
      files: [{
        path,
        content: existing => {
          if (!existing) {
            throw new InputError(`${path} is not in the platform repository`);
          }
          let out = existing;
          if (version) out = out.replace(/^(\s+version:\s*).*$/m, `$1${version}`);
          if (enabled !== undefined) out = out.replace(/^(\s+enabled:\s*).*$/m, `$1${enabled ? 'true' : 'false'}`);
          return out;
        },
      }],
    });
    res.json({ pullRequest: pr.url });
  });

  /**
   * A module's coded portal bundle (only for modules with allowCode), from its artifact. Browsers
   * load it with a script tag, which carries no Backstage token: it is code every portal user
   * receives anyway, so its path alone is open (plugin.ts), not the module API proxy.
   */
  router.get('/module-bundles/:module/bundle.js', async (req, res) => {
    const m = (await modulesNow()).find(x => x.name === req.params.module);
    if (!m?.allowCode) {
      throw new NotFoundError(`module ${req.params.module} has no allowed bundle`);
    }
    const cm = (await hub.listExperiences()).find(c => c.metadata?.labels?.['ssp.io/module'] === m.name);
    const js = cm?.binaryData?.['bundle.js'];
    if (!js) {
      throw new NotFoundError(`module ${m.name} has no bundle`);
    }
    res.setHeader('Content-Security-Policy', "default-src 'none'");
    res.type('application/javascript').send(Buffer.from(js, 'base64'));
  });

  // ---- Platform (what platform engineers publish) ---------------------------------------------

  router.get('/platform', async (req, res) => {
    const user = await caller(req);
    const counts = await Promise.all(PLATFORM_KINDS.map(k => hub.listCluster(k.plural, user).then(i => i.length).catch(() => 0)));
    res.json({
      items: PLATFORM_KINDS.map((k, i) => ({ ...k, count: counts[i], repoUrl: gitea?.repoUrl(k.repo) })),
    });
  });

  router.get('/platform/:kind', async (req, res) => {
    const k = platformKind(req.params.kind);
    if (!k) {
      throw new NotFoundError(`no platform kind ${req.params.kind}`);
    }
    const items = (await hub.listCluster(k.plural, await caller(req))).map(clean);
    res.json({ kind: { ...k, repoUrl: gitea?.repoUrl(k.repo) }, items });
  });

  // ---- Requests and production --------------------------------------------------------------------

  /** Cluster and application requests: open pull requests to fleet-np, then the hub's status. */
  router.get('/requests', async (req, res) => {
    const user = await caller(req);
    const [clusters, applications] = await Promise.all([hub.listClusters(user) as Promise<any[]>, hub.listApplications(user)]);
    let prs: Awaited<ReturnType<GiteaClient['openPullRequests']>> = [];
    let note: string | undefined;
    if (gitea) {
      try {
        prs = await gitea.openPullRequests('fleet-np');
      } catch (e: any) {
        note = `could not read pull requests: ${e.message}`;
        logger.warn(note);
      }
    } else {
      note = 'ssp.gitea is not configured: open pull requests are not shown';
    }
    res.json({ items: requestStatus(prs, clusters, applications), note });
  });

  /** Open pull requests of the repositories the portal changes, for review queues. */
  router.get('/pull-requests', async (req, res) => {
    await caller(req);
    const repos = String(req.query.repos ?? 'fleet-np,platform').split(',').map(r => name(r, 'repository'));
    if (!gitea) {
      res.json({ items: [], note: 'ssp.gitea is not configured' });
      return;
    }
    const items = [];
    const notes: string[] = [];
    for (const repo of repos) {
      try {
        for (const p of await gitea.openPullRequests(repo)) {
          items.push({ repo, ...p });
        }
      } catch (e: any) {
        notes.push(`${repo}: ${e.message}`);
      }
    }
    res.json({ items, note: notes.length ? notes.join('; ') : undefined });
  });


  logger.info('SSP backend plugin ready');
  return router;
}
