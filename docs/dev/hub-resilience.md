# Hub resilience (plan week 18, day 89)

For platform engineers. What keeps a hub available, and how it comes back.

## What a hub holds

Almost nothing that is not in Git. Lose a hub and its desired state comes back from the platform,
fleet and release repositories. Two things are not in Git:

- the identity roots: Key Vault in production; local `hack/backup.sh`
- the OCM registrations: re-created by SSP from `KubernetesCluster`s, and Cluster API adopts the
  existing clusters by name

`hack/backup.sh` and `hack/restore.sh` cover both locally. The disaster recovery drill (plan
week 25) rebuilds a hub from Git.

## Control plane

| Setting | np-hub and pr-hub (AKS) | Local (kind) |
|---|---|---|
| API server | AKS Standard tier (SLA), zone-redundant | One node |
| Nodes | Three zones, one system pool per zone; SSP, OCM and Flux spread with topology spread constraints | One node |
| etcd | Managed by AKS (backed up by the service); Velero for namespaced objects every 6 hours, 14 days kept | `hack/backup.sh` |
| SSP | Two replicas, leader election, PodDisruptionBudget (week 9) | Same |
| OCM hub controllers | Two replicas each (`ClusterManager` deploy mode) | One |

## When the hub is down

Clusters keep running what they run: OCM's agents keep applied work; only changes stop. Builds
and releases queue in Git. After recovery, Flux re-applies, and SSP re-renders without changing
deliveries (`hack/upgrade-check.sh` shows it).
