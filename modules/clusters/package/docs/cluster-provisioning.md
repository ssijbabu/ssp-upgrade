# How a cluster request becomes a cluster

1. **Request.** A pull request adds `np/clusters/<name>.yaml` (a `KubernetesCluster`) to the `fleet` repository (`pr/clusters/` for production). A platform engineer approves it.
2. **Apply.** Flux applies the folder to the hub as the `flux-fleet` service account. The admission webhook refuses requests from anyone else, and requests that do not fit their `ClusterType`: unknown type, environment or stack the type does not allow, unknown size, version the type does not offer, or a name that is not `<team>-<env>`.
3. **Create.** The SSP cluster controller creates a namespace named after the cluster and, in it, a Cluster API `Cluster` of the same name using the type's `ClusterClass`. For local clusters it also copies the type's `clusterResources` (the kindnet CNI) and adds a `ClusterResourceSet` that applies them once.
4. **Provision.** Cluster API's Docker provider starts the containers: a load balancer, the control plane node and the workers.
5. **Report.** The controller watches the Cluster API cluster and sets the request's phase and conditions: `Provisioning` until the control plane and workers are available, then `Registering`.
6. **Register.** SSP creates the cluster's set (`team-<team>`, `shared-<env>` or `platform-<stack>`) if it does not exist, a Role that lets OCM's importer read this cluster's kubeconfig Secret and nothing else, and the `ManagedCluster` with the set label. OCM's `ClusterImporter` finds the Cluster API cluster with the same name and namespace and installs the klusterlet. The phase stays `Registering` until OCM reports the cluster available.
7. **Add-ons.** The platform `Placement` `ssp-addons/ssp-managed-clusters` selects every cluster labelled `ssp.io/managed=true`, so OCM installs the platform add-ons. The phase becomes `Ready` once every add-on the type lists in `addOns` is available.

Changing `size` or `version` in the file scales or upgrades the cluster: SSP updates the Cluster API topology and Cluster API rolls the nodes. The cluster stays `Ready` while it rolls; the message shows progress.

Removing the file from Git deletes the request. The webhook refuses while applications are placed on the cluster. The controller then deletes, in order: the `ManagedCluster`, while the cluster still runs, so its agent can clean up what OCM put there; the Cluster API cluster, which removes the containers; anything left in OCM (for example work no agent can acknowledge any more); and the namespace.

The cluster's namespace and name are the same on purpose: OCM's importer looks for Cluster API cluster `<name>/<name>` for `ManagedCluster` `<name>`.
