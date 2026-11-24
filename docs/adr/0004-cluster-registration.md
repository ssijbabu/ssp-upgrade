# ADR-004: Registering clusters with OCM, and deleting them

- **Status:** Accepted (plan week 3)
- **Context:** KEP SSP-0001, Cluster Provisioning; constraint C-1 (no changes to OCM)

## Decision

1. **SSP creates the `ManagedCluster`** with the same name as the Cluster API cluster, `hubAcceptsClient: true`, the SSP labels and OCM's set label. OCM's `ClusterImporter` does the import; SSP never runs `clusteradm join`.
2. **Cluster sets are created on demand:** `team-<team>`, `shared-<env>`, `platform-<stack>`. They are never deleted by SSP.
3. **The importer gets read access to one Secret.** OCM's registration controller cannot read Secrets in cluster namespaces. SSP creates a Role allowing `get` on `<name>-kubeconfig` only, bound to `registration-controller-sa`. SSP's service account therefore needs `get` on Secrets.
4. **The importer uses `render-auto`,** so no per-cluster `cluster-import-config` Secret (with a bootstrap credential) is stored (SR-5).
5. **Ready** means: nodes ready (Cluster API), `ManagedClusterConditionAvailable` true, and every add-on in the type's `addOns` available. Platform add-ons reach every SSP cluster through one `Placement` over OCM's `global` set, selecting `ssp.io/managed=true`.
6. **Delete order: `ManagedCluster` first, while the cluster runs; then the Cluster API cluster; then a sweep; then the namespace.** OCM's hub only finishes deleting a `ManagedCluster` once its `ManifestWork`s are gone, and only the cluster's work agent removes them. Deleting the machines first (tried first, in this week) left the `ManagedCluster` and its works stuck forever. If leaving OCM takes more than five minutes (a broken agent), SSP deletes the machines anyway. After the machines are gone, SSP deletes any `ManagedCluster` that is left (including one the agent registered again in between) and releases `ManifestWork`s that no agent can acknowledge any more, by removing their cleanup finalizer. SSP's service account can patch `ManifestWork`s for this only.
7. **Deletion is refused while applications are placed on the cluster:** by the webhook (so Flux reports it) and by the cleaner (if the webhook was bypassed). Applications are `PlacementDecision`s in `app-*` namespaces.

## Consequences

- No OCM code change; two OCM settings (`ClusterImporter`, `render-auto`) and one Role per cluster.
- The KEP's delete order is updated to match.
- A cluster that died without leaving OCM is still cleaned up completely.
