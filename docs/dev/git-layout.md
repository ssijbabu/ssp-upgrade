# Git layout of the repositories

As in the KEP's "Git, Flux and Promotion". The `platform` and `fleet-np` fixtures are loaded into
the local Gitea by `hack/gitea.sh` (`hack/sync-fixtures.sh` pushes changes to a running hub).
The application repository and `releases-pr` are used from plan weeks 7 and 9; their layout is
fixed here so that the tooling (`kubectl ssp scaffold`, templates) writes the right paths.

```
platform/                         Flux Kustomization "platform", as flux-platform
├── kustomization.yaml
├── cluster-classes/              namespace ssp-cluster-classes: ClusterClass + templates, CNI
├── cluster-types/                ClusterType local-small, local-medium
├── component-types/              ClusterComponentType web-service (KEP: types/)
├── traits/                       ClusterTrait autoscaler, set-replicas-annotation
├── application-types/            ApplicationType standard
├── build-templates/              BuildTemplate (plan week 10)
└── addons/                       ClusterManagementAddOn + AddOnTemplate ssp-baseline, Placement in ssp-addons

fleet-np/                         one Flux Kustomization per folder, as flux-fleet
├── CODEOWNERS                    platform engineers approve every change (OQ 10)
├── clusters/                     KubernetesCluster, one file per cluster   -> fleet-np-clusters
├── environments/                 Environment dv, te                        -> fleet-np-environments
├── promotion-paths/              PromotionPath dv-to-te                    -> fleet-np-promotion-paths
├── applications/                 Application, one file per application     -> fleet-np-applications
└── cluster-sets/                 extra ManagedClusterSets (plan week 14; team-* and shared-* are created by SSP)

<application>/                    the team's repository (plan week 7), Kustomization per application,
└── deploy/                       as a service account that may write only app-<application>
    ├── components/               Component + Workload, one file per component (kubectl ssp scaffold component)
    └── bindings/
        ├── dv/                   ReleaseBinding for dv
        └── te/                   ReleaseBinding for te (allowed by PromotionPath dv-to-te)

releases-pr/                      pr-hub only; Operators are code owners (plan week 9)
└── apps/<application>/           exported ComponentReleases, pr ReleaseBindings, evidence
```

Folders that Flux applies have no `kustomization.yaml` on purpose: Flux then applies every file, so
a new request only needs a new file. **Remove requests by deleting files, never whole folders:** a
Kustomization whose path disappears reports an error and prunes nothing
([ocm-fanout](ocm-fanout.md)).

Flux's service accounts (`hack/manifests/flux-tenants.yaml`):

| Service account | May write |
|---|---|
| `flux-platform` | `ClusterType`, `ClusterComponentType`, `ClusterTrait`, `ApplicationType`, OCM add-on definitions; Cluster API objects and ConfigMaps in `ssp-cluster-classes`; the Placement and set binding in `ssp-addons` |
| `flux-fleet` | `KubernetesCluster`, `Application`, `Environment`, `PromotionPath` (all cluster-scoped: it cannot write any `app-*` namespace) |
