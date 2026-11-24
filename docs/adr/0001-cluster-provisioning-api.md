# ADR-001: Cluster provisioning API

- **Status:** Accepted (plan week 1, day 5)
- **Context:** KEP SSP-0001, section Cluster Provisioning

## Decision

1. Two cluster-scoped kinds in `ssp.io/v1alpha1`:
   - `ClusterType`, written by platform engineers, holds everything about *how* clusters of a kind are built: provider, Cluster API `ClusterClass`, allowed versions, named sizes, environments, stacks, add-ons, cluster resources, ClusterClass variables, network.
   - `KubernetesCluster`, requested by teams, holds only *what* they want: type, team, environment, stack, size, version.
2. SSP renders a Cluster API `Cluster` (`cluster.x-k8s.io/v1beta2`) with a ClusterClass topology. It does not render machine templates itself; the ClusterClass owns those.
3. Each cluster gets a namespace with its own name, holding the Cluster API `Cluster` of the same name. This matches OCM's `ClusterImporter` rule (`ManagedCluster X` imports Cluster API cluster `X/X`), so registration in week 3 needs no OCM change.
4. Providers sit behind a Java `ClusterProvider` interface. `local` (Cluster API Docker provider) is implemented; `aks` and `vks` fail with a clear message until week 13.
5. Type, team, environment and stack cannot change after creation (CRD CEL rule and webhook). Versions can only go up, to a version the type allows; a version the type later retires stays valid for clusters already on it.
6. Names: team clusters `<team>-<env>[-suffix]`, shared clusters `shared-<env>[-suffix]`, platform clusters `<stack>-<purpose>`.

## Consequences

- Platform engineers can change how clusters are built (new ClusterClass, new versions) without touching team requests.
- The CNI for local clusters is a cluster resource of the type, applied once through a `ClusterResourceSet`; later add-ons come through OCM (week 3).
- Server-side apply is required for Cluster API objects: Cluster API adds fields (for example `spec.controlPlaneRef`) that a full update would remove.
