# Glossary

Cluster terms come first, because SSP builds clusters before anything runs on them.

## Clusters

| Term | Meaning |
|---|---|
| **Hub** | The cluster that runs the OCM hub, Cluster API, Flux and SSP for one stack (`np-hub`, `pr-hub`). Created once, outside SSP. Locally it is the kind cluster `hub`. |
| **Stack** | `np` (non-production: `dv`, `te`) or `pr` (production). Each has its own hub; Git is the only link between them. |
| **Cluster type** (`ClusterType`) | A kind of cluster teams can request: provider, Cluster API `ClusterClass`, allowed Kubernetes versions, sizes, environments and add-ons. Published by platform engineers in the `platform` repository. |
| **Cluster request** (`KubernetesCluster`) | One cluster: type, team, environment, size, version. Added to the `fleet` repository (`np/` or `pr/`) with a pull request. |
| **Provider** | Where clusters run: `local` (Cluster API Docker provider), `aks` (CAPZ) or `vks` (vSphere Supervisor). Only `local` exists before week 13. |
| **Size** | A named node count from the type, for example `small` (1 control plane node, 1 worker). |
| **Phase** | Where a cluster request is: `Pending`, `Provisioning`, `Registering`, `Ready`, `Deleting` or `Failed`. |
| **Cluster set** | An OCM `ManagedClusterSet`: `team-<name>` for a team's clusters, `shared-<env>` for shared ones, `platform-<stack>` for platform clusters. SSP creates them when first needed. |
| **Platform add-on** | Software OCM installs on every SSP cluster through the `ssp-addons/ssp-managed-clusters` Placement, for example `ssp-baseline`. |
| **Managed cluster** | A cluster registered with the OCM hub (`ManagedCluster`). Each has its own namespace on the hub. |
| **ClusterClass** | A Cluster API template for a whole cluster. SSP clusters use the type's ClusterClass with a version and node counts. |

## Applications (from week 4)

| Term | Meaning |
|---|---|
| **Application** | A team's application; gets its own hub namespace `app-<name>`. |
| **Component** | One deployable part of an application, of a component type. |
| **Release** (`ComponentRelease`) | An immutable snapshot of a component, its type and traits. |
| **Binding** (`ReleaseBinding`) | A release bound to an environment, with overrides. |
| **Environment** | `dv`, `te` or `pr`; selects clusters by label. |
| **Executor** | The ServiceAccount OCM's work agent applies an application's manifests as, limited to that application's namespace. |
