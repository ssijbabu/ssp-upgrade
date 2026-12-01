# Git layout of the repositories

As in the KEP's "Git, Flux and Promotion", with ADR-015: SSP's own repositories are known by role
(`fleet`, `platform`, `releases`) through `PlatformRepositories`, each on a `GitHost`, and both stacks
read one `fleet` repository, each from its own folder. The fixtures are loaded into the local Gitea
by `hack/gitea.sh` (`hack/gitea-repos.sh`); `hack/sync-fixtures.sh` sends changes to a running hub.

```
platform/                         Flux Kustomization "platform", as flux-platform (both hubs)
├── kustomization.yaml
├── addons/                       ClusterManagementAddOn + AddOnTemplate ssp-baseline, Placement in ssp-addons
├── component-types/              ClusterComponentType web-service (KEP: types/)
├── traits/                       ClusterTrait autoscaler, set-replicas-annotation
├── application-types/            ApplicationType standard
├── git-hosts/                    GitHost per Git host, PlatformRepositories "default" (ADR-015)
└── modules/                      Module per enabled module, ModuleTrust

fleet/                            both hubs; one Flux Kustomization per folder, as flux-fleet
├── CODEOWNERS                    np/: platform engineers; pr/: Operators or platform engineers
├── README.md
├── np/                           the non-production hub
│   ├── clusters/                 KubernetesCluster, one file per cluster   -> fleet-clusters
│   ├── environments/             Environment dv, te                        -> fleet-environments
│   ├── promotion-paths/          PromotionPath dv-to-te                    -> fleet-promotion-paths
│   └── applications/             Application, one file per application     -> fleet-applications
└── pr/                           the production hub (only commits Gitea signed)
    ├── clusters/                 pr-build and the teams' production clusters
    ├── environments/             Environment pr
    ├── applications/             Applications that run in production (no repository)
    └── ssp-version.yaml          the SSP version and export schemas production runs

<application>/                    the team's repository, on any GitHost open to its team (ADR-015);
└── deploy/                       a Kustomization per application, as a service account that may
    ├── components/               write only app-<application>; Component + Workload per component
    └── bindings/
        ├── dv/                   ReleaseBinding for dv
        └── te/                   ReleaseBinding for te (allowed by PromotionPath dv-to-te)

releases-pr/                      production hub only, separate from fleet: production's only entry
└── apps/<application>/           exported ComponentReleases, pr ReleaseBindings, evidence
```

Folders that Flux applies have no `kustomization.yaml` on purpose: Flux then applies every file, so
a new request only needs a new file. **Remove requests by deleting files, never whole folders:** a
Kustomization whose path disappears reports an error and prunes nothing
([ocm-fanout](ocm-fanout.md)).

## Who approves what

`PlatformRepositories.spec.approvals` (in `platform/git-hosts/`) states the rules once; the provider
of the fleet's Git host checks that the host enforces each of them and reports it in
`status.approvals` and the condition `PolicyEnforced`:

| Repository | Folder | Approved by | Locally (Gitea) |
|---|---|---|---|
| `fleet` | `/np/` | platform engineers | the `ssp/approval` status check (Gitea has one approver list per branch) |
| `fleet` | `/pr/` | Operators or platform engineers | the `ssp/approval` status check |
| `platform` | `/` | platform engineers | Gitea's approvers (team `platform-engineers`) |
| `releases-pr` | `/` | Operators | Gitea's approvers (team `operators`) |

The git-gitea provider posts `ssp/approval` on every open pull request of `fleet`: failure until a
member of each touched folder's groups approved, success after. The branch requires the check, so
an Operator's approval cannot merge a non-production change and nobody merges a change without
the right approval. On the production hub, while `PolicyEnforced` is false, the production-stack
module suspends the Kustomizations that apply `fleet/pr/` and `releases-pr` and raises an incident.

The production hub applies `fleet` and `releases-pr` only at commits signed by Gitea (merges and
commits through its API). Scripts therefore never push to them: `hack/sync-fixtures.sh` and
`hack/gitea-commit.py` commit through the API, which Gitea signs.

## Flux's service accounts

`hack/manifests/flux-tenants.yaml`:

| Service account | May write |
|---|---|
| `flux-platform` | `ClusterType`, `ClusterComponentType`, `ClusterTrait`, `ApplicationType`, `GitHost`, `PlatformRepositories`, modules, OCM add-on definitions; Cluster API objects and ConfigMaps in `ssp-cluster-classes`; the Placement and set binding in `ssp-addons` |
| `flux-fleet` | `KubernetesCluster`, `Application`, `Environment`, `PromotionPath` (all cluster-scoped: it cannot write any `app-*` namespace) |
| `flux-releases` | exported releases and pr bindings in `app-*` (production hub) |

## Git hosts

| GitHost | Locally | Used for |
|---|---|---|
| `gitea` | organisation `ssp` (`http://hub-control-plane:30300/ssp`; alias `http://gitea-http.gitea.svc.cluster.local:3000/ssp`) | `platform`, `fleet`, `releases-pr`, the fixture applications |
| `gitea-labs` | organisation `labs` of the same Gitea | a second host for team applications, so more than one host is always in use |

Both are served by the git-gitea module with the `ssp-bot` user's token (`ssp-system/gitea-ssp-bot`
on each hub, `hack/git-hosts.sh`). `kubectl get githosts` shows each host's state and capabilities.
