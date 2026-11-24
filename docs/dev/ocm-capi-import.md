# How OCM imports a Cluster API cluster

Notes from week 1 (day 3), read from the OCM source (`pkg/registration/hub/importer`).

- Enabled by the `ClusterImporter` registration feature gate on the `ClusterManager`.
- The importer handles a `ManagedCluster` that is not yet imported (condition `ManagedClusterImportSucceeded` not true) when a provider owns it. The Cluster API provider owns `ManagedCluster X` if Cluster API cluster `X/X` exists, or the one named by annotation `cluster.x-k8s.io/cluster: <namespace>/<name>`.
- It waits for the Cluster API cluster phase to be provisioned, reads the `<name>-kubeconfig` Secret Cluster API writes, and applies the klusterlet to the new cluster. The klusterlet's bootstrap kubeconfig uses the hub's API server address (from `cluster-info`) and the `agent-registration-bootstrap` service account.
- In kind, `cluster-info` holds `https://hub-control-plane:6443`, which local clusters reach over the shared `kind` Docker network.

SSP relies on this from week 3; `hack/import-demo.sh` shows it by hand.

## What the import needs (found running the week 1 demo)

Two settings, neither a change to OCM:

1. **Read access to the one kubeconfig Secret.** OCM's registration controller (`registration-controller-sa` in `open-cluster-management-hub`) has no permission to read Secrets in cluster namespaces. Without it the import stops with `KubeConfigGetFailed: secrets "<name>-kubeconfig" is forbidden`. Grant a Role in the cluster's namespace allowing `get` on `secrets` with `resourceNames: [<name>-kubeconfig]` only, bound to that service account. `hack/import-demo.sh` creates it, and the SSP cluster controller creates it for every cluster (`OcmObjects.importerAccess`). To grant it, SSP's own service account must be able to read Secrets.
2. **The `render-auto` renderer.** By default the importer renders the klusterlet from a per-cluster `cluster-import-config` Secret, which would hold a bootstrap credential (against SR-5). With `ClusterManager.spec.registrationConfiguration.importerConfiguration.renderers: [render-auto]` it builds the bootstrap config itself from a short-lived token for the `agent-registration-bootstrap` service account. `hack/kind-up.sh` sets this.

With both, a local cluster went from `ManagedCluster` creation to `Joined` and `Available` in under two minutes.
