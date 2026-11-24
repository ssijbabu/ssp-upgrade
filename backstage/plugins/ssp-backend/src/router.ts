import express from 'express';
import Router from 'express-promise-router';
import { HttpAuthService, LoggerService, UserInfoService } from '@backstage/backend-plugin-api';
import { InputError, NotFoundError } from '@backstage/errors';
import { HubClient } from './hub';
import { GiteaClient } from './gitea';
import { requestStatus } from './requests';
import { componentsWithReleases } from './components';
import { pin, promotable, repoName } from './promotion';
import { bindingRows, ProductionPullRequest, ProductionRow, productionView } from './production';
import { clean, PLATFORM_KINDS, platformKind } from './platform';
import { incidents } from './incidents';
import { bindingPath, newBinding, pipeline, withState } from './deploy';
import { EXPORT_SCHEMA, exportedBinding, exportFiles } from './export';
import { currentRelease, previousRelease, rollbackBody } from './rollback';
import { NoticeBus, streamNotices } from './events';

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

const DURATION = /^[0-9]+[smhd]$/;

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

  router.get('/clusters', async (req, res) => {
    res.json({ items: await hub.listClusters(await caller(req)) });
  });

  router.get('/clusters/:name', async (req, res) => {
    const cluster = await hub.getCluster(req.params.name, await caller(req));
    if (!cluster) {
      throw new NotFoundError(`cluster ${req.params.name} not found`);
    }
    res.json(cluster);
  });

  router.get('/clusters/:name/addons', async (req, res) => {
    res.json({ items: await hub.listAddOns(req.params.name, await caller(req)) });
  });

  /** Every add-on of every cluster, one row each (fleet health). */
  router.get('/addons', async (req, res) => {
    const items = (await hub.listAllAddOns(await caller(req))).map((a: any) => {
      const cond = (t: string) => (a.status?.conditions ?? []).find((c: any) => c.type === t);
      return {
        cluster: a.metadata.namespace,
        name: a.metadata.name,
        available: cond('Available')?.status === 'True',
        degraded: cond('Degraded')?.status === 'True',
        message: cond('Available')?.message ?? '',
      };
    });
    res.json({ items });
  });

  router.get('/cluster-types', async (req, res) => {
    res.json({ items: await hub.listClusterTypes(await caller(req)) });
  });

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
    const [components, releases, bindings, builds] = await Promise.all([
      hub.listInApplication(app, 'components', user),
      hub.listInApplication(app, 'componentreleases', user),
      hub.listInApplication(app, 'releasebindings', user),
      hub.listInApplication(app, 'buildruns', user),
    ]);
    res.json({ items: componentsWithReleases(components, releases, bindings, builds) });
  });

  /** An application's managed resources (plan week 20). */
  router.get('/applications/:name/resources', async (req, res) => {
    const items = (await hub.listInApplication(req.params.name, 'resources', await caller(req))).map((r: any) => {
      const ready = (r.status?.conditions ?? []).find((c: any) => c.type === 'Ready');
      return {
        name: r.metadata.name,
        type: r.spec?.type,
        environment: r.spec?.environment,
        parameters: r.spec?.parameters ?? {},
        ready: ready?.status === 'True',
        message: ready?.message ?? '',
        outputs: r.status?.outputs ?? {},
        clusters: (r.status?.clusters ?? []).map((c: any) => ({ name: c.name, state: c.state })),
      };
    });
    res.json({ items });
  });

  /** Where an application's source lives, for links. */
  router.get('/applications/:name/repository', async (req, res) => {
    const repo = await appRepo(req.params.name, await caller(req));
    res.json({ name: repo, url: gitea?.repoUrl(repo) });
  });

  // ---- Build ---------------------------------------------------------------------------------------

  /** Build now (as kubectl ssp build run): at the given commit, or the one Flux last fetched. */
  router.post('/applications/:name/components/:component/builds', async (req, res) => {
    const user = await caller(req);
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    const c = await hub.getInApplication(app, 'components', component, user);
    if (!c?.spec?.build) {
      res.status(409).json({ error: `component ${component} has no spec.build: it deploys a prebuilt image` });
      return;
    }
    const revision = String(req.body?.revision ?? '') || (await hub.applicationRevision(app, user));
    if (!revision || !/^[0-9a-f]{7,40}$/.test(revision)) {
      res.status(409).json({ error: 'no commit to build: Flux has not fetched the repository yet; give a commit' });
      return;
    }
    const run = await hub.createBuildRun(app, component, revision, user);
    logger.info(`build ${run.metadata?.name} of ${app}/${component} at ${revision}`);
    res.json({ name: run.metadata?.name, revision });
  });

  router.get('/applications/:name/builds/:build/logs', async (req, res) => {
    try {
      res.json({ items: await hub.buildLogs(name(req.params.name, 'application'), name(req.params.build, 'build'), await caller(req)) });
    } catch (e: any) {
      res.status(409).json({ error: e.message });
    }
  });

  /** Recent builds of every application. */
  router.get('/builds', async (req, res) => {
    const runs = await hub.listAll('buildruns', await caller(req));
    const items = runs
      .sort((a: any, b: any) => String(b.metadata.creationTimestamp).localeCompare(String(a.metadata.creationTimestamp)))
      .slice(0, Number(req.query.limit ?? 20))
      .map((r: any) => ({
        application: String(r.metadata.namespace).replace(/^app-/, ''),
        name: r.metadata.name,
        component: r.spec?.component ?? r.spec?.template ?? '',
        revision: r.spec?.revision ?? '',
        phase: r.status?.phase ?? 'Pending',
        message: r.status?.message,
        started: r.status?.startedAt ?? r.metadata.creationTimestamp,
        finished: r.status?.finishedAt,
      }));
    res.json({ items });
  });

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

  /** Export to production (as kubectl ssp release export): a pull request to releases-pr. */
  router.post('/applications/:name/components/:component/export', async (req, res) => {
    const user = await caller(req);
    const app = name(req.params.name, 'application');
    const release = name(req.body?.release, 'release');
    const from = name(req.body?.from ?? 'te', 'environment');
    const to = name(req.body?.to ?? 'pr', 'environment');
    const g = requireGitea();
    const accepted = /^exportSchemas:\s*\[([^\]]*)\]/m.exec((await g.fileContent('releases-pr', 'schema.yaml')) ?? '');
    if (accepted && !accepted[1].replace(/[\s"']/g, '').split(',').includes(EXPORT_SCHEMA)) {
      res.status(409).json({ error: `production reads export schema ${accepted[1]}, the portal writes ${EXPORT_SCHEMA}` });
      return;
    }
    const [r, bindings, builds, application] = await Promise.all([
      hub.getInApplication(app, 'componentreleases', release, user),
      hub.listInApplication(app, 'releasebindings', user),
      hub.listInApplication(app, 'buildruns', user),
      hub.getApplication(app, user),
    ]);
    if (!r) {
      throw new NotFoundError(`no release ${release} in app-${app}`);
    }
    const out = exportFiles({ application: app, release: r, bindings, builds, repositoryUrl: application?.spec?.repository?.url, from, to });
    if (out.error || !out.files) {
      res.status(409).json({ error: out.error });
      return;
    }
    const pr = await g.pullRequest({
      repo: 'releases-pr', branch: `export/${release}-${to}`, files: out.files,
      title: `Release ${r.spec.component} ${release} to ${to}`, body: out.evidence ?? '',
    });
    logger.info(`export of ${app}/${release} to ${to}: pull request ${pr.url}`);
    res.json({ pullRequest: pr.url });
  });

  /**
   * Rollback: back to the release the environment ran before (its binding's status.history), as a
   * pull request. Production goes to releases-pr (an Operator approves); dv and te to the
   * application's repository.
   */
  router.post('/applications/:name/components/:component/rollback', async (req, res) => {
    const user = await caller(req);
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    const env = name(req.body?.environment, 'environment');
    const g = requireGitea();
    const ofComponent = (b: any) => b.spec?.environment === env && (b.spec?.component === component || String(currentRelease(b) ?? '').startsWith(`${component}-`));
    const prodEnvs = production ? await production.listEnvironments(user).catch(() => []) : [];
    const isProduction = prodEnvs.some((e: any) => e.metadata?.name === env);
    const binding = isProduction
      ? (await production!.listAllBindings(user)).find(b => b.metadata?.namespace === `app-${app}` && ofComponent(b))
      : (await hub.listInApplication(app, 'releasebindings', user)).find(ofComponent);
    if (!binding) {
      throw new NotFoundError(`${component} is not deployed in ${env}`);
    }
    const prev = previousRelease(binding);
    if (!prev) {
      res.status(409).json({ error: `${env} has no earlier release of ${component} to roll back to` });
      return;
    }
    const from = currentRelease(binding);
    const body = rollbackBody({ component, environment: env, from, to: prev.release, since: prev.since, production: isProduction, follows: !binding.spec?.release });
    const title = `Roll back ${component} in ${env} to ${prev.release}`;
    let pr;
    if (isProduction) {
      const releaseFile = `apps/${app}/releases/${prev.release}.yaml`;
      if (!(await g.fileContent('releases-pr', releaseFile))) {
        res.status(409).json({ error: `${prev.release} is not in releases-pr (${releaseFile}); export it instead` });
        return;
      }
      const path = `apps/${app}/bindings/${component}-${env}.yaml`;
      pr = await g.pullRequest({
        repo: 'releases-pr', branch: `rollback/${component}-${env}-${prev.release}`, title, body,
        files: [{ path, content: existing => exportedBinding(existing, `app-${app}`, component, env, prev.release) }],
      });
    } else {
      if (!(await hub.getInApplication(app, 'componentreleases', prev.release, user))) {
        res.status(409).json({ error: `release ${prev.release} no longer exists in app-${app}` });
        return;
      }
      const repo = await appRepo(app, user);
      pr = await g.pullRequest({
        repo, branch: `rollback/${component}-${env}-${prev.release}`, title, body,
        files: [{ path: bindingPath(component, env), content: existing => pin(existing, component, env, prev.release) }],
      });
    }
    logger.info(`rollback of ${app}/${component} in ${env} to ${prev.release}: pull request ${pr.url}`);
    res.json({ release: prev.release, pullRequest: pr.url });
  });

  // ---- Observe (plan weeks 22 and 23) -----------------------------------------------------------

  function observerQuery(req: express.Request, keys: string[]): string {
    const q = new URLSearchParams();
    for (const k of keys) {
      const v = req.query[k];
      if (v === undefined || v === '') continue;
      const s = String(v);
      if (k === 'environment') name(s, 'environment');
      if (k === 'since' && !DURATION.test(s)) throw new InputError(`invalid since: ${s}`);
      if (k === 'limit' && !/^[0-9]{1,4}$/.test(s)) throw new InputError(`invalid limit: ${s}`);
      q.set(k, s);
    }
    const out = q.toString();
    return out ? `?${out}` : '';
  }

  router.get('/applications/:name/components/:component/logs', async (req, res) => {
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    await caller(req);
    try {
      res.json({ items: await hub.observer(`/observer/v1/applications/${app}/components/${component}/logs${observerQuery(req, ['environment', 'since', 'limit'])}`) });
    } catch (e: any) {
      res.status(502).json({ error: e.message });
    }
  });

  router.get('/applications/:name/components/:component/metrics', async (req, res) => {
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    await caller(req);
    try {
      res.json({ items: await hub.observer(`/observer/v1/applications/${app}/components/${component}/metrics${observerQuery(req, ['environment'])}`) });
    } catch (e: any) {
      res.status(502).json({ error: e.message });
    }
  });

  /** The component's alert rules (alert-rules trait) and whether each is firing, per environment. */
  router.get('/applications/:name/components/:component/alerts', async (req, res) => {
    const app = name(req.params.name, 'application');
    const component = name(req.params.component, 'component');
    await caller(req);
    try {
      res.json({ items: await hub.observer(`/observer/v1/applications/${app}/components/${component}/alerts${observerQuery(req, ['environment'])}`) });
    } catch (e: any) {
      res.status(502).json({ error: e.message });
    }
  });

  /** Incidents on release bindings: one application's, or every application's. */
  router.get('/incidents', async (req, res) => {
    const app = req.query.application ? name(req.query.application, 'application') : undefined;
    res.json({ items: incidents(await hub.listIncidentEvents(app ? `app-${app}` : undefined, await caller(req))) });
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

  /** Production: what runs and what waits (read-only), and releases waiting for an Operator. */
  router.get('/production', async (req, res) => {
    const notes: string[] = [];
    let rows: ProductionRow[] = [];
    if (production) {
      try {
        rows = productionView(await production.listAllBindings(await caller(req)));
      } catch (e: any) {
        notes.push(`could not read the production hub: ${e.message}`);
        logger.warn(notes[notes.length - 1]);
      }
    } else {
      notes.push('ssp.production.kubeconfigContext is not configured: production bindings are not shown');
    }
    let pullRequests: ProductionPullRequest[] = [];
    if (gitea) {
      try {
        pullRequests = (await gitea.openPullRequests('releases-pr')).map((p: any) => ({
          number: p.number,
          title: p.title,
          url: p.url,
          user: p.user,
        }));
      } catch (e: any) {
        notes.push(`could not read releases-pr pull requests: ${e.message}`);
      }
    }
    res.json({ items: rows, pullRequests, note: notes.length ? notes.join('; ') : undefined });
  });

  logger.info('SSP backend plugin ready');
  return router;
}
