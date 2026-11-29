# ADR-015: Git host contract, and one fleet repository

- **Status:** Proposed (2026-11-29). Changes ADR-009 items 1 and 3 (the fleet repositories and how
  production checks what it applies); `releases-pr` stays the only entry into production.
- **Context:** ADR-009 (production stack), ADR-010 (core and modules), ADR-013 (extension
  contracts), OQ 1 in [identity](../dev/identity.md) (Git host authentication)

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

Organisations run SSP on Gitea, GitHub, GitLab or Azure DevOps, and those hosts differ exactly
where SSP's controls depend on them:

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
never on a provider (enforced by ArchUnit, as for modules today). Each stack enables exactly one
provider.

### 2. A `GitHost` object describes the host, per stack

One cluster-scoped `GitHost` named `default` per hub, applied from the platform repository:

```yaml
apiVersion: ssp.io/v1alpha1
kind: GitHost
metadata: {name: default}
spec:
  provider: azure-devops              # gitea | github | gitlab | azure-devops
  url: https://dev.azure.com/contoso/ssp
  auth:                               # how SSP and Flux reach the host
    workloadIdentity: {clientId: 00000000-0000-0000-0000-000000000000}
    # or: secretRef: {name: git-host-token}
  repositories:                       # by role; code never names a repository
    fleet:    {name: fleet,       branch: main}
    platform: {name: platform,    branch: main}
    releases: {name: releases-pr, branch: main}
  approvals:                          # the rules, stated once
    - {repository: fleet,    path: /np/, groups: [platform-engineers]}
    - {repository: fleet,    path: /pr/, groups: [operators, platform-engineers]}
    - {repository: releases, path: /,    groups: [operators]}
  productionIntegrity: signedArtifact # signedCommits | signedArtifact
  manageSettings: false               # true: the provider also applies the host's settings
status:
  capabilities: [pullRequests, files, events, fluxSource, fluxNotification, approvals, signedArtifact]
  approvals:
    - {repository: fleet, path: /pr/, enforcedBy: native, enforced: true}   # native | ssp-check
  conditions:
    - {type: Ready, status: "True"}
    - {type: PolicyEnforced, status: "True"}
```

Application repositories stay where they are (`Application.spec.repository.url`), on the same
host.

### 3. Repositories by role; one fleet repository

| Role | Repository | Read by | Contents |
|---|---|---|---|
| `fleet` | one repository, a folder per stack | np hub: `np/`; pr hub: `pr/` | `np/{clusters,environments,promotion-paths,applications}`, `pr/{clusters,environments,applications}`, `pr/ssp-version.yaml` |
| `platform` | unchanged | both hubs | platform kinds, add-ons, modules |
| `releases` | `releases-pr`, unchanged and separate | pr hub | exported releases, `pr` bindings, evidence |

Each hub keeps one Flux Kustomization per folder under the existing scoped service accounts
(`flux-fleet`, `flux-releases`). `releases-pr` stays separate so that a mistake in an ordinary
`fleet` change can never reach production releases. Code, templates and the CLI refer to roles
(`fleet`, with the stack's folder) instead of `fleet-np` and `fleet-pr`.

### 4. What a provider implements

| Capability | Used by | Gitea | GitHub | GitLab | Azure DevOps |
|---|---|---|---|---|---|
| `pullRequests`: open one with file adds, edits and deletes on a new branch; list open ones; read state and approvals | portal templates, deploy, promote, export, rollback, Requests page | REST | REST | REST | REST |
| `files`: read a file at a ref; web links to files, pull requests and repositories | portal | ✓ | ✓ | ✓ | ✓ |
| `events`: push, pull request and review events, normalised | portal notices (`NoticeSource`), build triggers | webhook or polling | webhook | webhook | service hook |
| `fluxSource`: the Flux source for a repository role or application repository, with authentication | core, production-stack | `GitRepository` | `GitRepository` | `GitRepository` | `GitRepository`, `provider: azure` |
| `fluxNotification`: commit status from Flux | Flux | `gitea` | `github` | `gitlab` | `azuredevops` |
| `approvals`: check (and with `manageSettings`, apply) `spec.approvals` | `GitHost.status` | SSP check | `CODEOWNERS` + ruleset | `CODEOWNERS` sections (Premium); SSP check on Free | required reviewers per path |
| `signedCommits` / `signedArtifact` | production-stack | merge key | web-flow key | instance key, if set up | signed artifact only |
| CLI adapter: open a pull request as the user | `kubectl ssp` | Gitea API | `gh` | `glab` | `az repos` |

A provider lists what it supports in `status.capabilities`. A feature whose capability is missing
says so in the portal and CLI instead of failing.

### 5. Where the code runs

- **On the hub**, the provider module runs one service behind the portal's module proxy
  (ADR-013 contract 9, signed user headers). The portal backend and the controllers call it and
  never a host's API themselves; the portal's Gitea client goes away.
- **In the CLI**, pull requests are opened as the user with their own Git login (no platform
  bot), so the CLI has a small adapter per provider, chosen from `GitHost.spec.provider`.
- The portal still opens pull requests with one token (ADR-003, threat model T12). Opening them as
  the signed-in user is a provider capability for later, not part of this decision.

### 6. Approval rules are checked, not assumed

Each provider compares the host's real settings with `spec.approvals` and reports each rule in
`status.approvals` and the condition `PolicyEnforced`. Where the host cannot enforce a rule
itself (Gitea, GitLab Free), the provider posts a required status check, `ssp/approval`, which
fails a pull request touching the rule's path until a member of its groups has approved; the
branch must require that check, and the provider verifies that it does.

With `manageSettings: false` (the default, since many organisations do not give SSP admin rights
on their Git host) the provider only checks and reports; with `true` it also applies the settings.

**On the pr stack, `PolicyEnforced` must be true.** While it is false, the production-stack module
suspends the Flux Kustomizations for `fleet/pr/` and `releases-pr` and raises an incident saying
which rule is not enforced. A misconfigured branch policy then stops production changes instead of
silently dropping the Operator's approval.

### 7. Production integrity is a setting

The production-stack module reads `spec.productionIntegrity`:

- **`signedCommits`:** the pr hub applies `fleet/pr/` and `releases-pr` only at commits signed by
  the host (`GitRepository.spec.verify`, the provider supplies the key). Gitea, GitHub, and GitLab
  once its signing is set up. Merge methods that the host does not sign (rebase) must be off; the
  provider checks it.
- **`signedArtifact`:** a pipeline on the host runs on every merge to the branch, publishes the
  folder as an OCI artifact and signs it with cosign; the pr hub reads that artifact
  (`OCIRepository` with cosign verification) instead of Git. The provider supplies the pipeline
  definition. Required for Azure DevOps, which does not sign merges; possible on any host.

The np hub reads Git directly with either setting.

### 8. Scope

One Git host per stack. Application repositories on another host than the fleet (for example
GitHub while the fleet is on Azure DevOps) are out of scope for now.

## Consequences

- Moving SSP to another Git host is configuration (`GitHost`) plus enabling its provider module;
  no change in core, the other modules, templates or the CLI.
- Production's controls (Operator approval, only approved merges applied) are reported by SSP on
  every host, and production stops when they are not in place.
- Host-specific code lives in one module per host; the portal's direct Gitea client and the
  repository names spread through the code go away.
- More moving parts: a provider service per stack, a status check on Gitea and GitLab Free, and on
  Azure DevOps a pipeline and an OCI registry in the production path.
- Settings on the Git host (branch protection, `CODEOWNERS`, reviewers, signing) are still made by
  the host's administrators unless `manageSettings` is true; the provider tells them what is
  missing.

### Migration

1. Add the contract and the `GitHost` kind; move today's Gitea code into `git-gitea` with no change
   in behaviour.
2. Create `fleet` from `fleet-np` (into `np/`) and `fleet-pr` (into `pr/`). On each hub, hand the
   objects over without pruning: set `prune: false` on the old Kustomizations, apply the new ones
   (which adopt the same objects), then delete the old ones. Archive `fleet-np` and `fleet-pr`.
3. Replace repository names in templates, portal, CLI, scripts, tests and docs with roles.
4. Add the provider for the host production will use; then others when needed.

## Alternatives considered

- **Stay on Gitea only.** Rejected: production will run on an organisation's own host (OQ 1).
- **Backstage's own actions per host** (`publish:github:pull-request`, ...). Covers the portal's
  templates only; not the controllers, the CLI, Flux sources, approval checks or production
  integrity.
- **A host library inside core.** Puts every host's code in the core artifact, against ADR-010's
  line; providers as modules keep core small and let a host be added without a core release.
- **Keep `fleet-np` and `fleet-pr`.** Rejected: both stacks are to read one repository. With
  approvals stated per folder (decision 6) one repository keeps production's approval rule.
- **Fold `releases-pr` into `fleet`.** Rejected: it is production's only entry; keeping it separate
  keeps that entry narrow and its history a list of releases only.

## Open questions

1. **Which host production uses.** OQ 1 prefers one that federates with Entra (Azure DevOps); that
   decides which provider is built after Gitea, and whether `signedArtifact` is needed at all.
2. **More than one host per stack** (decision 8), if a team's application repositories live
   elsewhere.
3. **GitLab Free**: supported through the `ssp/approval` check, or Premium required.
4. **Pull requests as the signed-in user from the portal** (ADR-003), per provider.
