# API reference

The generated CRDs in [`config/crd/`](../../config/crd/) are the source of truth for field names, types, defaults and validation. Summary:

## ClusterType (`ssp.io/v1alpha1`, cluster-scoped)

| Field | Required | Meaning |
|---|---|---|
| `spec.provider` | yes | `local`, `aks` or `vks` |
| `spec.clusterClass` | yes | `{name, namespace}` of the Cluster API ClusterClass |
| `spec.kubernetesVersions` | yes | Versions teams may request |
| `spec.sizes` | yes | Map of size name to `{controlPlane, workers}` |
| `spec.environments` | yes | Environments the type may be used for |
| `spec.stacks` | no (`[np]`) | `np`, `pr` |
| `spec.workerClass` | no (`default-worker`) | Machine deployment class for workers |
| `spec.addOns` | no | Add-ons (OCM `ManagedClusterAddOn` names) that must be available before a cluster is Ready |
| `spec.clusterResources` | no | ConfigMaps applied once to each new cluster |
| `spec.variables` | no | ClusterClass variable values |
| `spec.network` | no | `{pods, services, serviceDomain}` |

## KubernetesCluster (`ssp.io/v1alpha1`, cluster-scoped, short name `kc`)

| Field | Required | Meaning |
|---|---|---|
| `spec.type` | yes | ClusterType name. Cannot change. |
| `spec.team` | yes | Team, `shared` or `platform`. Cannot change. |
| `spec.environment` | yes | Environment. Cannot change. |
| `spec.stack` | no (`np`) | Cannot change. |
| `spec.size` | no (`small`) | Can change (scale). |
| `spec.version` | yes | Can only go up, to a version the type allows. |
| `status.phase` | | `Pending`, `Provisioning`, `Registering`, `Ready`, `Deleting`, `Failed` |
| `status.conditions` | | `InfrastructureReady`, `ControlPlaneReady`, `WorkersReady`, `Registered`, `AddOnsHealthy`, `Ready` |
| `status.clusterRef` | | The Cluster API cluster (`<name>/<name>`) |
| `status.kubernetesVersion` | | Version all nodes run |
| `status.controlPlane`, `status.workers` | | `{desired, ready}` |

- [Status reference](status.md): every condition SSP sets and what to do about it
- [Release notes](release-notes.md)
