# ADR-015: Git host contract, several hosts at once, and one fleet repository

- **Status:** Accepted (2026-11-30); implemented with the Gitea provider (see STATUS.md). Proposed
  2026-11-29, revised 2026-11-30 (several Git hosts at once). Changes
  ADR-009 items 1 and 3 (the fleet repositories and how production checks what it applies);
  `releases-pr` stays the only entry into production.
- **Context:** ADR-005 (`Application.spec.repository`), ADR-009 (production stack), ADR-010 (core
  and modules), ADR-013 (extension contracts), OQ 1 in [identity](../dev/identity.md) (Git host
  authentication)

## Context

SSP runs on Git: Flux applies what is merged, and every change a person makes is a pull request.
Today that Git is Gitea, and the code assumes it:

- the portal backend talks to Gitea's API directly (`gitea.ts`: pull requests, file contents,
  links, activity polling), and the templates name the repository (`repo: fleet-np`);
- the CLI opens pull requests with Gitea's API or `gh` (`GitRepo.java`);
- core creates Flux `GitRepository` objects for application repositories; the build module
  rewrites Gitea URLs and reacts to Gitea pushes;
- production trust rests on Gitea's merge key (`GitRepository.spec.verify`), set up by scripts;
- `fleet-np`, `fleet-pr` and `releases-pr` are named in about 100 files.

Organisations use Gitea, GitHub, GitLab and Azure DevOps, and often **several at once**: one team's
application is on GitHub, another's on GitLab, a third's on Azure DevOps, while the platform's own
repositories are on whichever host the platform team uses. SSP has to work with all of them in the
same stack, at the same time.

The hosts differ exactly where SSP's controls depend on them:

| | Approval by folder | Host signs merges |
|---|---|---|
| Gitea | No (one approver list per branch) | Yes |
| GitHub | Yes: `CODEOWNERS` + ruleset | Yes, merge and squash (not "rebase and merge") |
| GitLab | Yes: `CODEOWNERS` sections, Premium and up | Only when web commit signing is set up; not rebases |
| Azure DevOps | Yes: required reviewers with a path filter | No |

Separately, the non-production and production stacks are to read **one** fleet repository instead
of `fleet-np` and `fleet-pr`.

## Decision

### 1. Git hosts are providers of a core contract

Core defines the **Git host contract** (in `sdk/`); **provider modules** implement it:
`git-gitea`, `git-github`, `git-gitlab`, `git-azure-devops`. This is the pattern the clusters
module already uses for cluster providers. Core and the other modules depend on the contract only,
never on a provider (enforced by ArchUnit, as for modules today).

**A stack enables as many providers as it has kinds of host**, and every call goes to the provider
of the host that holds the repository in question. Nothing in core, the portal or the CLI assumes
there is only one.

### 2. A `GitHost` object per host

Each Git host the stack uses is one cluster-scoped `GitHost`, applied from the platform
repository. Its name is how everything else refers to it. One provider serves any number of
`GitHost` objects, so two instances of the same product (github.com and a GitHub Enterprise
Server, or two Azure DevOps organisations) are two objects:

```yaml
apiVersion: ssp.io/v1alpha1
kind: GitHost
metadata: {name: ado-contoso}
spec:
  provider: azure-devops              # gitea | github | gitlab | azure-devops
  url: https://dev.azure.com/contoso  # repositories under this URL belong to this host
  auth:                               # how SSP and Flux reach this host
    workloadIdentity: {clientId: 00000000-0000-0000-0000-000000000000}
    # or: githubApp: {appId: 123, installationId: 456, secretRef: {name: github-app}}
    # or: secretRef: {name: ado-contoso-token}
  identity: entra                     # how host users map to SSP users: entra | email | none
  applications:                       # which teams may keep application repositories here
    teams: ["*"]                      # default: any team; or a list
  manageSettings: false               # true: the provider also applies the host's settings
status:
  capabilities: [pullRequests, files, events, fluxSource, fluxNotification, approvals, signedArtifact]
  conditions:
    - {type: Ready, status: "True"}   # reachable with the given auth
---
apiVersion: ssp.io/v1alpha1
kind: GitHost
metadata: {name: github}
spec:
  provider: github
  url: https://github.com/contoso
  auth: {githubApp: {appId: 123, installationId: 456, secretRef: {name: github-app}}}
  identity: email
  applications: {teams: [payments, search]}
---
apiVersion: ssp.io/v1alpha1
kind: GitHost
metadata: {name: gitlab}
spec:
  provider: gitlab
  url: https://gitlab.contoso.internal
  auth: {secretRef: {name: gitlab-token}}
  identity: email
```

A `GitHost` holds the connection and nothing about SSP's own repositories, so adding a host for a
team's applications never touches the platform's settings.

### 3. The platform's repositories: by role, on one named host each

SSP's own repositories are described once per stack, in a cluster-scoped `PlatformRepositories`
named `default`. Each role names the `GitHost` it lives on:

```yaml
apiVersion: ssp.io/v1alpha1
kind: PlatformRepositories
metadata: {name: default}
spec:
  fleet:    {host: ado-contoso, name: ssp/fleet,       branch: main}
  platform: {host: ado-contoso, name: ssp/platform,    branch: main}
  releases: {host: ado-contoso, name: ssp/releases-pr, branch: main}
  approvals:                          # the rules, stated once
    - {repository: fleet,    path: /np/, groups: [platform-engineers]}
    - {repository: fleet,    path: /pr/, groups: [operators, platform-engineers]}
    - {repository: releases, path: /,    groups: [operators]}
  productionIntegrity: signedArtifact # signedCommits | signedArtifact
status:
  approvals:
    - {repository: fleet, path: /pr/, enforcedBy: native, enforced: true}   # native | ssp-check
  conditions:
    - {type: PolicyEnforced, status: "True"}
```

| Role | Repository | Read by | Contents |
|---|---|---|---|
| `fleet` | one repository, a folder per stack | np hub: `np/`; pr hub: `pr/` | `np/{clusters,environments,promotion-paths,applications}`, `pr/{clusters,environments,applications}`, `pr/ssp-version.yaml` |
| `platform` | unchanged | both hubs | platform kinds, add-ons, modules, `GitHost` and `PlatformRepositories` |
| `releases` | `releases-pr`, unchanged and separate | pr hub | exported releases, `pr` bindings, evidence |

The roles may sit on different hosts, but the usual and recommended setup is all three on the
platform team's host. Each hub keeps one Flux Kustomization per folder under the existing scoped
service accounts (`flux-fleet`, `flux-releases`). `releases-pr` stays separate so that a mistake
in an ordinary `fleet` change can never reach production releases. Code, templates and the CLI
refer to roles (`fleet`, with the stack's folder) instead of `fleet-np` and `fleet-pr`.

`PlatformRepositories` and the `GitHost` objects it names are applied from `platform`, which
Flux reads with a source bootstrapped outside SSP (as today); SSP does not manage the source it is
installed from.

### 4. Application repositories: each on its own host

An application keeps its repository where its team works (`Application.spec.repository`, ADR-005).
The host is found from the URL: the `GitHost` whose `spec.url` is the longest prefix of
`spec.repository.url`. `spec.repository.host` may name it instead, for hosts whose URLs overlap.

- Admission refuses an `Application` whose repository matches no `GitHost`, or a host whose
  `spec.applications.teams` does not include the application's `owner.team`.
- Core asks that host's provider for the Flux source (`GitRepository` with that host's
  authentication, in `app-<name>`), and links, file reads, events and build triggers for the
  application all go to the same provider.
- When a template creates a new application, the user picks among the hosts open to their team;
  the provider creates the repository where it can (`repositories` capability), otherwise the
  template asks for the URL of an existing one.
- Deploy, promote, export and rollback open their pull requests in `fleet` or `releases`, on the
  platform host, whatever host the application's code is on. Changes to the application's own
  repository go to the application's host.

Application repositories feed the np stack only. Production reads `fleet/pr/` and `releases-pr`
alone (ADR-009), so production integrity (decision 8) concerns the platform host, not the
application hosts.

### 5. What a provider implements

| Capability | Used by | Needed on | Gitea | GitHub | GitLab | Azure DevOps |
|---|---|---|---|---|---|---|
| `pullRequests`: open one with file adds, edits and deletes on a new branch; list open ones; read state and approvals | portal templates, deploy, promote, export, rollback, Requests page | platform host; application hosts for templates that edit the application repository | REST | REST | REST | REST |
| `files`: read a file at a ref; web links to files, pull requests and repositories | portal | every host | ✓ | ✓ | ✓ | ✓ |
| `repositories`: create a repository for a new application | portal templates | application hosts (optional) | ✓ | ✓ | ✓ | ✓ |
| `events`: push, pull request and review events, normalised and tagged with the `GitHost` name | portal notices (`NoticeSource`), build triggers | every host | webhook or polling | webhook | webhook | service hook |
| `fluxSource`: the Flux source for a repository, with that host's authentication | core, production-stack | every host | `GitRepository` | `GitRepository`, `provider: github` for an App | `GitRepository` | `GitRepository`, `provider: azure` |
| `fluxNotification`: commit status from Flux | Flux | every host | `gitea` | `github` | `gitlab` | `azuredevops` |
| `approvals`: check (and with `manageSettings`, apply) the approval rules | `PlatformRepositories.status` | hosts of `fleet` and `releases` | SSP check | `CODEOWNERS` + ruleset | `CODEOWNERS` sections (Premium); SSP check on Free | required reviewers per path |
| `signedCommits` / `signedArtifact` | production-stack | hosts of `fleet` and `releases` | merge key | web-flow key | instance key, if set up | signed artifact only |
| CLI adapter: open a pull request as the user | `kubectl ssp` | every host the user works on | Gitea API | `gh` | `glab` | `az repos` |

A provider lists what each of its hosts supports in that `GitHost`'s `status.capabilities`. A
feature whose capability is missing on the host concerned says so in the portal and CLI instead of
failing; the same feature keeps working for applications on other hosts.

### 6. Where the code runs

- **On the hub**, each enabled provider module runs one service behind the portal's module proxy
  (ADR-013 contract 9, signed user headers), serving all `GitHost` objects of its provider. A core
  **router** in the portal backend and in the controllers takes a repository (a role or an
  application), resolves its `GitHost` and calls that provider; neither calls a host's API itself.
  The portal's Gitea client goes away.
- **Webhooks** arrive per host at `/git/<GitHost name>/events`, are checked with that host's
  secret and normalised by its provider; the portal's change stream and the build module see one
  kind of event whatever the host.
- **The portal** merges lists across hosts: the Requests page shows open pull requests from the
  platform host and from the hosts of the applications the user can see, each linking to its own
  host.
- **In the CLI**, pull requests are opened as the user with their own Git login (no platform
  bot). The CLI reads the `GitHost` list, picks the adapter for the repository's host and tells the
  user which login is missing (`gh auth login`, `glab auth login`, `az login`) if any.
- The portal still opens pull requests with one credential per host (ADR-003, threat model T12).
  Opening them as the signed-in user is a provider capability for later, not part of this decision.

### 7. Approval rules are checked, not assumed

The provider of the platform host compares the host's real settings with
`PlatformRepositories.spec.approvals` and reports each rule in `status.approvals` and the
condition `PolicyEnforced`. Where the host cannot enforce a rule itself (Gitea, GitLab Free), the
provider posts a required status check, `ssp/approval`, which fails a pull request touching the
rule's path until a member of its groups has approved; the branch must require that check, and the
provider verifies that it does. Group names are the host's own; `identity` on the `GitHost` says
how its users map to SSP's (Entra) users for notices and for showing who changed what.

With `manageSettings: false` (the default, since many organisations do not give SSP admin rights
on their Git host) the provider only checks and reports; with `true` it also applies the settings.

**On the pr stack, `PolicyEnforced` must be true.** While it is false, the production-stack module
suspends the Flux Kustomizations for `fleet/pr/` and `releases-pr` and raises an incident saying
which rule is not enforced. A misconfigured branch policy then stops production changes instead of
silently dropping the Operator's approval.

Branch rules in application repositories belong to their teams; SSP does not check them.

### 8. Production integrity is a setting

The production-stack module reads `PlatformRepositories.spec.productionIntegrity`, and the
providers of the `fleet` and `releases` hosts must support it (otherwise `PolicyEnforced` is
false):

- **`signedCommits`:** the pr hub applies `fleet/pr/` and `releases-pr` only at commits signed by
  the host (`GitRepository.spec.verify`, the provider supplies the key). Gitea, GitHub, and GitLab
  once its signing is set up. Merge methods that the host does not sign (rebase) must be off; the
  provider checks it.
- **`signedArtifact`:** a pipeline on the host runs on every merge to the branch, publishes the
  folder as an OCI artifact and signs it with cosign; the pr hub reads that artifact
  (`OCIRepository` with cosign verification) instead of Git. The provider supplies the pipeline
  definition. Required for Azure DevOps, which does not sign merges; possible on any host.

The np hub reads Git directly with either setting.

## Consequences

- Teams keep their applications on the host they already use; one stack serves applications on
  GitHub, GitLab, Azure DevOps and Gitea side by side.
- Adding a host is configuration (a `GitHost`) plus enabling its provider module, if not enabled
  yet; moving the platform's repositories is a change to `PlatformRepositories`. Neither changes
  core, the other modules, templates or the CLI.
- Production's controls (Operator approval, only approved merges applied) are reported by SSP on
  every host, and production stops when they are not in place.
- Host-specific code lives in one module per host; the portal's direct Gitea client and the
  repository names spread through the code go away.
- An outage of one host affects only what lives there: its applications cannot build or change,
  others carry on. An outage of the platform host stops every deploy and promotion, as today.
- More moving parts: one provider service per kind of host, a credential and a webhook secret per
  host, a status check on Gitea and GitLab Free, and on Azure DevOps a pipeline and an OCI registry
  in the production path.
- Users may need a login on several hosts for the CLI; the portal needs none of theirs.
- Settings on the Git hosts (branch protection, `CODEOWNERS`, reviewers, signing) are still made by
  the hosts' administrators unless `manageSettings` is true; the provider tells them what is
  missing.

### Migration

1. Add the contract, the `GitHost` and `PlatformRepositories` kinds and the router; move today's
   Gitea code into `git-gitea` with no change in behaviour. The local stacks get one `GitHost`
   (`gitea`).
2. Create `fleet` from `fleet-np` (into `np/`) and `fleet-pr` (into `pr/`). On each hub, hand the
   objects over without pruning: set `prune: false` on the old Kustomizations, apply the new ones
   (which adopt the same objects), then delete the old ones. Archive `fleet-np` and `fleet-pr`.
3. Replace repository names in templates, portal, CLI, scripts, tests and docs with roles, and
   resolve application repositories through their `GitHost`.
4. Add the providers for the hosts in use, starting with the platform host production will use.
   The local environment gets a second host (a second Gitea organisation registered as its own
   `GitHost`) so that tests cover more than one host from the start.

## Alternatives considered

- **Stay on Gitea only.** Rejected: production will run on an organisation's own host (OQ 1), and
  teams' applications are on several hosts.
- **One host per stack.** Rejected: teams on different hosts would need separate stacks, or would
  have to move their repositories.
- **Mirror every application repository into the platform host.** Keeps one host for SSP, but adds
  a sync that lags and fails, and links and pull requests point at the mirror instead of where the
  team works.
- **Backstage's own actions per host** (`publish:github:pull-request`, ...). Covers the portal's
  templates only; not the controllers, the CLI, Flux sources, approval checks or production
  integrity.
- **A host library inside core.** Puts every host's code in the core artifact, against ADR-010's
  line; providers as modules keep core small and let a host be added without a core release.
- **Platform repositories inside the `GitHost`.** Rejected: with several hosts, the roles would be
  spread over objects that must agree; one `PlatformRepositories` states them once.
- **Keep `fleet-np` and `fleet-pr`.** Rejected: both stacks are to read one repository. With
  approvals stated per folder (decision 7) one repository keeps production's approval rule.
- **Fold `releases-pr` into `fleet`.** Rejected: it is production's only entry; keeping it separate
  keeps that entry narrow and its history a list of releases only.

## Open questions

1. **Which host holds the platform repositories in production.** OQ 1 prefers one that federates
   with Entra (Azure DevOps); that decides which provider is built after Gitea, and whether
   `signedArtifact` is needed at all.
2. **User identity on hosts that do not federate with Entra** (`identity: email` or `none`):
   whether matching by email is good enough for notices and audit, or such hosts need a mapping.
3. **GitLab Free**: supported through the `ssp/approval` check, or Premium required.
4. **Pull requests as the signed-in user from the portal** (ADR-003), per provider.
5. **Application repositories on a host the hub cannot reach** (a team's private network): out of
   scope, or a pull-based mirror per host.
