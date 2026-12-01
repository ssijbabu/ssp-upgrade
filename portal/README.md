# The SSP portal (Backstage)

TypeScript, because Backstage is (KEP constraint C-2 allows this one exception). Everything the
portal needs is in this folder: the Backstage app in [app/](app) with the SSP plugins as workspace
packages, and the templates in [templates/](templates). The `portal` module
([modules/portal](../modules/portal)) runs it on a hub.

The portal follows OpenChoreo's: a home page, navigation and Create page for each persona;
applications with their components; and a component page with Build, Deploy, Releases, Endpoints,
Dependencies, Logs, Metrics and Incidents tabs. Every change it makes is a pull request someone
reviews, except "Build now", which starts a build run as `kubectl ssp build run` does.

## Personas

| Persona | Home page | Navigation |
|---|---|---|
| Developer | deployments Ready and not, failed builds, create cards, recent builds, incidents of the last day | Home, Applications, Builds, Incidents, Create, Requests |
| Platform engineer | clusters Ready, add-ons not available, pull requests to review (fleet, platform), platform create cards | Home, Platform, Clusters, Applications, Requests, Create |
| Operator | releases waiting for approval (releases-pr), production Ready / waiting / failing | Home, Production, Applications, Incidents |
| SRE | incidents, not Ready in production and in dv/te, clusters not Ready | Home, Incidents, Health, Clusters, Production, Applications |

The persona comes from the signed-in user's groups (`developers`, `platform-engineers`,
`operators`, `sre`), and "View as" in the navigation rail switches it (kept in the browser). It changes
what the portal shows, not what the user may do: the hub's RBAC and who may merge in Git decide that.

## Look

The portal has its own design, not Backstage's: a navigation rail, plain page headers with
breadcrumbs, its own tables, status badges, panels and tiles, and light and dark themes. It lives in
[`plugins/ssp/src/ui`](plugins/ssp/src/ui): `styles.ts` (design tokens as CSS variables, and the
classes), `components.tsx` (Page, Header, TabbedLayout, InfoCard, Table, StatusBadge, ...; same
props as the Backstage components they replace), `shell.tsx` (layout and navigation) and `theme.tsx`
(Material UI themes for form fields, dialogs and the Backstage pages SSP does not own, such as the
catalog and the template forms). Pages import from `../ui`, not from `@backstage/core-components`.

The tools are the portal's own pages too: Catalog (`/ssp/catalog`, kinds as tabs, filters in the
column headers), entity pages with a relations diagram, APIs, Docs and Register. Templates run in
the portal's own form (`/ssp/create/<namespace>/<template>`, steps, review) and progress page
(`/ssp/tasks/<id>`); `ui/form.tsx` renders the parameter schemas SSP's templates use. Backstage's own
pages (`/catalog`, `/create`, `/docs`) still work by URL but are not in the navigation.

## Pages (under `/ssp`)

| Page | Shows | Actions |
|---|---|---|
| `/` | the persona's home page | |
| `/applications`, `/applications/:app` | Overview (components and their state per environment), Cell diagram (React Flow: the application as a cell per environment, its components, calls between them and out of the cell, ingress from the organization and the internet), Deploy (component × environment), Builds, Resources, Dependencies, Incidents | Onboard application, Create component, Create resource |
| `/applications/:app/components/:name` | Overview, Build (builds, logs of a build), Deploy (the promotion pipeline in React Flow: an environment card per node, a Promote or Export button on each path), Releases, Endpoints, Dependencies, Logs, Metrics, Incidents | Build now; Deploy, Promote, Undeploy/Redeploy (pull requests to the application's repository); Export to production (pull request to releases-pr) |
| `/create` | application resources (application, component, resource, cluster) and platform resources (environment, promotion path, cluster type, component type, trait, endpoint type, resource type, build template, application type) | each opens its template |
| `/platform`, `/platform/:kind` | the platform's objects on the hub, kind by kind, with their definitions | Create through the kind's template |
| `/clusters`, `/clusters/:name` | cluster requests, status, add-on health | Request a cluster |
| `/builds`, `/incidents`, `/health` | builds, incidents and deployments of every application; add-ons of every cluster | |
| `/requests` | cluster and application requests from pull request to Ready | |
| `/production` | what runs in production and what waits, releases waiting for an Operator | |

## Templates

All 13 templates in [templates/](templates) end in the action `ssp:git:pull-request` (ADR-015),
which opens one pull request with one or more files: in a repository by role (`repository: fleet`,
`platform` or `releases`; `fleet` paths go into the stack's folder, `np/` or `pr/`), or in an
application's own repository (`application:`), on whichever Git host it is. With `kustomize: true`
each new file is also listed in its folder's `kustomization.yaml`. The old name
`ssp:gitea:pull-request` (with `repo: fleet-np`, `fleet-pr`, `platform`, `releases-pr`) still works
for module forms written before. The seven platform type templates are YAML editors, generated
by [hack/backstage/platform-templates.py](../hack/backstage/platform-templates.py) from the fixtures.

## Packages

| Path | Package | Does |
|---|---|---|
| [`app/plugins/ssp-backend`](app/plugins/ssp-backend) | `@internal/plugin-ssp-backend` | The portal's API at `/api/ssp`: hub reads; build runs and build logs (from the build cluster); logs and metrics (observer API, with short-lived tokens of `ssp-system/ssp-portal`); incidents (Incident events); deploy, undeploy, promote and export as pull requests; platform objects; pull requests to review; production (read-only). Also `catalogModuleSsp` (the hub's objects in the catalog) and `scaffolderModuleSsp` (`ssp:git:pull-request`); Git through the hosts' provider modules (`git.ts`, ADR-015) |
| [`app/plugins/ssp`](app/plugins/ssp) | `@internal/plugin-ssp` | The pages above, and the portal's design system (`src/ui`): `AppShell`, `SspNav`, the light and dark themes |
| [`app/`](app) | | The Backstage app (a Yarn workspace: `packages/app`, `packages/backend`, `plugins/*`). SSP changes `App.tsx` (`/` opens the persona home; the portal's layout and themes replace Backstage's) and the navigation (`Sidebar.tsx`). Config: `app-config.local.yaml` (local run), `app-config.hub.yaml` (the portal module on a local hub), `app-config.production.yaml` |

## Run locally

Needs Node.js 24 and Yarn (`corepack enable`). From the repository root:

```bash
portal/app/start.sh
```

It installs the dependencies on first run (`yarn install` in `portal/app`) and starts the portal
at http://localhost:3001 (Gitea has 3000). Edits to
the plugins show up without a sync step. The portal module's image is built by
[hack/portal-image.sh](../hack/portal-image.sh) from the same folder.

`app-config.local.yaml`:

```yaml
ssp:
  kubeconfigContext: kind-hub              # the hub to read
  impersonateUsers: false                  # call the hub as the signed-in user: not built yet (ADR-003)
  stack: np                                # this hub's folder in the fleet repository
  production: {kubeconfigContext: kind-pr-hub}        # production, read-only
```

## Limits

- The portal holds no Git credential: every pull request is opened by the Git host's provider
  module with the host's token (ADR-015; locally the `ssp-bot` user), and the backend reads the hub
  with its own kubeconfig. The portal does not act as the signed-in user yet (ADR-003, threat
  model T12). Reviews in Git and the hub's admission still apply.
- Logs and metrics use the portal's service account, so everyone using the portal sees what a
  viewer sees.
- Unit tests: `yarn backstage-cli repo test` in `portal/app` (or `yarn backstage-cli package test` in a plugin). ESLint is not set up for the
  plugins.
