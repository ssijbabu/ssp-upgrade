# Cluster types: local, AKS, VKS

For application teams and platform engineers. Which `ClusterType` to request (plan week 13).

| Type | Where | Control plane | Use it for |
|---|---|---|---|
| `local-small`, `local-medium` | Docker containers on the hub's machine (Cluster API Docker provider) | kubeadm, in a container | Development and the end-to-end tests |
| `aks-standard` | Azure Kubernetes Service, through CAPZ | Managed by Azure | Most team clusters |
| `aks-private` | AKS with a private API server | Managed by Azure | Clusters that must not have a public API endpoint |
| `vks-small`, `vks-medium` | vSphere Kubernetes Service, on the Supervisor | VKS | On-premises workloads |

Request one the same way for every provider:

```
kubectl ssp cluster create --type aks-standard --team payments --env dv --size small --repo <fleet-np checkout>
```

Backstage shows each cluster's provider and the type's estimated monthly cost for its size.

## What SSP sets for you

- **AKS:** workload identity and the OIDC issuer are always on (applications federate with Entra;
  no stored secret), and the cluster is one machine pool sized by `size`. Location, subscription,
  VM size and private API server come from the type.
- **VKS:** the cluster is created in your team's vSphere Namespace (`<team>-<stack>`) on the
  Supervisor, with the type's VM class and storage class.

## For platform engineers

- **AKS** needs CAPZ on the hub, authenticating with workload identity, and the `ssp-aks`
  ClusterClass. Both are in `fixtures/platform/cloud`, which is not applied locally.
- **VKS** needs, for each Supervisor, a ServiceAccount in every team's vSphere Namespace that may
  create Cluster API clusters, and its kubeconfig in the hub Secret
  `ssp-system/<spec.supervisor.kubeconfigSecret>` (key `kubeconfig`). SSP creates the cluster there,
  reads its status there, and copies the guest cluster's kubeconfig to `<cluster>/<cluster>-kubeconfig`
  on the hub.
- **Open:** OCM's importer imports only clusters whose Cluster API `Cluster` is on the hub, so a
  VKS cluster's OCM registration needs `clusteradm join` with a short-lived token until SSP
  imports it itself. This is recorded in STATUS.
