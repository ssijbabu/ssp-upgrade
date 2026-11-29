# The local environment

`hack/kind-up.sh` builds everything on one kind cluster, `hub`:

```
host
├── kind cluster "hub" (Docker socket mounted)
│   ├── OCM hub ............ clusteradm init; ClusterImporter + ManifestWorkReplicaSet enabled
│   ├── Cluster API ........ clusterctl init --infrastructure docker (+ cert-manager)
│   ├── Gitea .............. http://localhost:3000 (org ssp: platform, fleet-np)
│   ├── Flux ............... platform (as flux-platform); fleet-np clusters, environments,
│   │                        promotion-paths, applications (as flux-fleet)
│   └── SSP ................ ssp-system: controllers + admission webhook; hub RBAC and admission policy
└── local clusters ......... Docker containers created by Cluster API: <name>-lb, <name>-<cp>, <name>-md-0-...
```

| Script | Does |
|---|---|
| `hack/tools.sh` | Downloads pinned `clusterctl` and `clusteradm` to `bin/` |
| `hack/kind-up.sh [--no-ssp]` | Creates the hub and installs everything; safe to rerun |
| `hack/gitea.sh` | Gitea with users `ssp-admin` and `developer`; loads `fixtures/` |
| `hack/flux.sh` | Flux, its service accounts and sources |
| `hack/deploy-core.sh` | Builds core's image, loads it into kind, applies core's CRDs and installs the core chart |
| `hack/portal-image.sh [backstage-workspace]` | Builds the portal module's image from `portal/app` (with a workspace that has `node_modules`) and its Gitea token Secret |
| `hack/portal-ingress.sh [--remove]` | The portal at http://localhost:7080 (np) or http://127.0.0.1:7081 (`SSP_STACK=pr`) (node port 30780); a forwarder container on hubs created before `kind-hub.yaml` mapped the port |
| `hack/publish-modules.sh [module...]` | Builds, packages, pushes and signs modules into the hub's registry; the module manager installs the enabled ones |
| `hack/import-demo.sh` | Week 1 demo: a hand-made Cluster API cluster imported into OCM |
| `hack/sync-fixtures.sh [repo]` | Pushes changed fixtures to the running Gitea |
| `hack/dev-clusters.sh [--delete]` | Requests (or removes) `payments-dv`, `payments-te`, `shared-te` |
| `hack/fanout-demo.sh [--delete]` | Week 4: a hand-written `ManifestWorkReplicaSet` from Git runs nginx on `payments-dv` and `payments-te` |
| `hack/executor-demo.sh [cluster]` | Week 4: proves a `ManifestWork` executor's limits |
| `hack/app-repo.sh <application>` | Week 7: creates the application's repository in Gitea from `fixtures/apps/<application>` |
| `hack/webhook-cert-rotation.sh` | Week 7: renews the webhook certificate while calling the webhook; no call may fail |
| `hack/perf-baseline.sh [N] \| --delete` | Week 8: performance baseline with N components ([performance](performance.md)) |
| `hack/kind-down.sh` | Deletes local clusters and the hub |
| `hack/update-fixtures.sh` | Regenerates the ClusterClass and CNI fixtures from the Cluster API release |
| `hack/update-crds.sh` | Copies generated CRDs to `config/crd/` |

Versions are pinned in `hack/versions.env`.

## Gitea

`ssp-admin` owns the `ssp` organisation and may push to `main`; it stands in for the platform engineers who review. `developer` has write access to `fleet-np` but must use pull requests: `main` needs one approval. Credentials and API tokens are in `.local/gitea.env` (not committed).

## Troubleshooting

| Symptom | Check |
|---|---|
| Request stays `Registering` | `kubectl get managedcluster <name> -o yaml` (import conditions) and `kubectl -n <name> get managedclusteraddons` |
| Request stays `Pending` or `Provisioning` | `kubectl -n <name> get cluster,machines` and `clusterctl describe cluster <name> -n <name>` |
| Nodes never Ready | The kindnet `ClusterResourceSet`: `kubectl -n <name> get clusterresourcesetbinding` |
| Request never appears | `flux get kustomizations`, and the webhook's verdict in `kubectl -n flux-system describe kustomization fleet-np-clusters` |
| `kubectl apply` of a request is refused | Expected: requests come from Git (`flux-fleet`) only |
| Docker runs out of memory | Each local cluster uses about 1.5 GB; delete clusters you are not using |

## Backstage

The portal is [portal/app](../../portal/app), a Backstage app with the SSP plugins as workspace
packages: `portal/app/start.sh`, then http://localhost:3001. See [portal/README.md](../../portal/README.md).

## End-to-end suites

| Suite | Tag | Needs | Runs |
|---|---|---|---|
| `ApiValidationIT`, `ApplicationOnboardingIT`, `DeliveryIT`, `BindingLifecycleIT`, `ClusterRequestSmokeIT` | `pr` | hub + `hack/dev-clusters.sh` | every pull request (a few minutes) |
| `ClusterProvisioningIT` | `nightly` | hub | nightly (about 20 minutes) |

`./mvnw -Pe2e verify -pl e2e -am -De2e.groups=pr` (or `nightly`; leave it out for all).
