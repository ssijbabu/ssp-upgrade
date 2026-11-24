# ADR-006: Application delivery through `ManifestWorkReplicaSet` and executors

- **Status:** Accepted (plan week 4; the plan calls it ADR-005)
- **Context:** KEP SSP-0001, From ReleaseBinding to ManifestWork; [ocm-fanout](../dev/ocm-fanout.md)

## Decision

1. **One `Placement` and one `ManifestWorkReplicaSet` per component and environment**, named
   `<component>-<environment>`, in `app-<application>`. OCM's replica-set controller creates the
   per-cluster `ManifestWork`s; SSP never writes into cluster namespaces for applications.
2. **Clusters are reachable only through bound sets.** SSP creates a `ManagedClusterSetBinding` in
   `app-<application>` for each of the application's `clusterSets`; only SSP holds
   `managedclustersets/bind`.
3. **Every application work runs as `ssp-app-<application>`** in the application's namespace on
   the cluster. A platform-owned `ManifestWork` `ns-<application>` (no executor), rendered from the
   `ApplicationType`, creates that namespace, the ServiceAccount and its Role first.
4. **Hub limits.** SSP's service account gets `execute-as` only for `ssp-app-*` executors. People
   and Flux never get `*` on `manifestworks` (it includes `execute-as`). A
   `ValidatingAdmissionPolicy` (plan week 5) allows only SSP to write `Placement`s and
   `ManifestWorkReplicaSet`s in `app-*`, and only with the executor `ssp-app-<application>`.
5. **Status** comes from the replica set's `summary` and each work's feedback rules (for example a
   Deployment's `availableReplicas`).

## Consequences

- Proven in week 4: fan-out to `payments-dv` and `payments-te` from Git; a work running as a
  namespaced executor cannot write elsewhere and reports the refusal; OCM refuses a hub user without
  `execute-as`.
- A wrong template cannot write outside its application's namespace, even on a shared cluster.
- Removing a Flux path does not prune; teams remove bindings by deleting files, never folders
  (documented in [ocm-fanout](../dev/ocm-fanout.md)).
