# The SSP portal (Backstage)

TypeScript, because Backstage is (KEP constraint C-2 allows this one exception). They live here
until the portal work moves to its own `ssp-backstage` repository.

The portal follows OpenChoreo's: a home page, navigation and Create page for each persona;
applications with their components; and a component page with Build, Deploy, Releases, Endpoints,
Dependencies, Logs, Metrics and Incidents tabs. Every change it makes is a pull request someone
reviews, except "Build now", which starts a build run as `kubectl ssp build run` does.

## Personas

| Persona | Home page | Navigation |
|---|---|---|
| Developer | deployments Ready and not, failed builds, create cards, recent builds, incidents of the last day | Home, Applications, Builds, Incidents, Create, Requests |
| Platform engineer | clusters Ready, add-ons not available, pull requests to review (fleet-np, platform), platform create cards | Home, Platform, Clusters, Applications, Requests, Create |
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

All 13 templates in [templates/](templates) end in the action `ssp:gitea:pull-request`, which
opens one pull request with one or more files: in a named repository (fleet-np, platform), or in an
application's own repository (`application:`); with `kustomize: true` each new file is also listed
in its folder's `kustomization.yaml`. The seven platform type templates are YAML editors, generated
by [hack/backstage/platform-templates.py](../hack/backstage/platform-templates.py) from the fixtures.

## Packages

| Path | Package | Does |
|---|---|---|
| [`plugins/ssp-backend`](plugins/ssp-backend) | `@internal/plugin-ssp-backend` | The portal's API at `/api/ssp`: hub reads; build runs and build logs (from the build cluster); logs and metrics (observer API, with short-lived tokens of `ssp-system/ssp-portal`); incidents (Incident events); deploy, undeploy, promote and export as pull requests; platform objects; pull requests to review; production (read-only). Also `catalogModuleSsp` (the hub's objects in the catalog) and `scaffolderModuleSsp` (`ssp:gitea:pull-request`) |
| [`plugins/ssp`](plugins/ssp) | `@internal/plugin-ssp` | The pages above, and the portal's design system (`src/ui`): `AppShell`, `SspNav`, the light and dark themes |
| [`app/`](app) | | The app files SSP changes in the Backstage app: `App.tsx` (`/` opens the persona home; the portal's layout and themes replace Backstage's), the navigation (`Sidebar.tsx`), `app-config.local.yaml`, `sync-ssp-plugins.sh` |

## Run locally

The Backstage app is `../ssp-backstage` (not in Git). `sync-ssp-plugins.sh` there copies the
plugins and `app/` into it; `start.sh` syncs and starts it at http://localhost:3001.

```bash
cp backstage/app/sync-ssp-plugins.sh ../ssp-backstage/   # once, after changing it
../ssp-backstage/start.sh
```

`app-config.local.yaml`:

```yaml
ssp:
  kubeconfigContext: kind-hub              # the hub to read
  impersonateUsers: false                  # call the hub as the signed-in user: not built yet (ADR-003)
  fleetRepoUrl: http://localhost:3000/ssp/fleet-np
  gitea: {baseUrl: http://localhost:3000, org: ssp, token: ${SSP_GITEA_TOKEN}}
  observer: {serviceAccount: ssp-system/ssp-portal}   # logs and metrics
  production: {kubeconfigContext: kind-pr-hub}        # production, read-only
```

## Limits

- One Gitea token (the local developer's) opens every pull request, and the backend reads the hub
  with its own kubeconfig: the portal does not act as the signed-in user yet (ADR-003, threat
  model T12). Reviews in Git and the hub's admission still apply.
- Logs and metrics use the portal's service account, so everyone using the portal sees what a
  viewer sees.
- Unit tests: `yarn backstage-cli package test` in each plugin. ESLint is not set up for the
  plugins.
