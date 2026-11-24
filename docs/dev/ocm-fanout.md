# Fan-out and executors on SSP clusters

Plan week 4 proved the two OCM mechanisms application delivery is built on, on clusters SSP
provisioned. Both are scripted and can be repeated on the local hub (`hack/kind-up.sh` and
`hack/dev-clusters.sh` first).

## Fan-out: `ManifestWorkReplicaSet` through a `Placement`

`hack/fanout-demo.sh` commits [hack/demo/fanout-nginx](../../hack/demo/fanout-nginx) to
`fleet-np/demo/fanout-nginx`; a Flux `Kustomization` (`hack/manifests/flux-demo.yaml`) applies it:

| Object | Namespace | Does |
|---|---|---|
| `ManagedClusterSetBinding` `team-payments` | `fanout-demo` | Lets placements in the namespace use the set |
| `Placement` `nginx` | `fanout-demo` | Selects `ssp.io/environment in (dv, te)` in `team-payments`: `payments-dv`, `payments-te` |
| `ManifestWorkReplicaSet` `nginx` | `fanout-demo` | Namespace and nginx Deployment, rollout `All`, feedback `availableReplicas` |

OCM's `ManifestWorkReplicaSet` controller (feature gate `ManifestWorkReplicaSet`, enabled by
`hack/kind-up.sh`) creates one `ManifestWork` per selected cluster in the cluster's namespace,
labelled `work.open-cluster-management.io/manifestworkreplicaset=fanout-demo.nginx`. The replica
set's `status.summary` reached `{"applied":2,"available":2,"total":2}`.

`hack/fanout-demo.sh --delete` removes it again through Git.

> Removing a Flux `Kustomization`'s path from Git does **not** prune: Flux reports the path missing
> and keeps everything. Commit an empty `kustomization.yaml` (`resources: []`) first, let Flux
> prune, then remove the folder.

## Executors: what a work may write on the cluster

`hack/executor-demo.sh [cluster]` (default `payments-dv`):

1. A platform `ManifestWork` without executor (it runs as the work agent) creates namespace
   `exec-demo`, ServiceAccount `ssp-app-exec-demo`, and a Role and RoleBinding for ConfigMaps in
   `exec-demo` only.
2. A `ManifestWork` with
   `spec.executor.subject: {type: ServiceAccount, serviceAccount: {namespace: exec-demo, name: ssp-app-exec-demo}}`
   writes ConfigMap `exec-demo/inside` (applied) and `default/outside`, which is refused:
   `Applied=False`, "not allowed to apply the resource configmaps, default outside". The work's
   own `Applied` condition is `False` with reason `AppliedManifestWorkFailed`.
3. On the hub, a user who may create `ManifestWork`s but lacks `execute-as` is refused by OCM's
   webhook: "user exec-demo-user cannot manipulate the Manifestwork with executor
   exec-demo/ssp-app-exec-demo in namespace payments-dv".

### Hub permission to use an executor

Creating or changing a `ManifestWork` with an executor needs, in the cluster namespace:

```yaml
- apiGroups: [work.open-cluster-management.io]
  resources: [manifestworks]
  verbs: [execute-as]
  resourceNames: ["system:serviceaccount:<namespace>:<serviceaccount>"]
```

**`verbs: ["*"]` on `manifestworks` includes `execute-as` for every executor.** Roles that let
people or controllers write `ManifestWork`s must list their verbs explicitly.

OCM only checks this when `spec.executor` is set. A work without executor runs as the work agent,
which is cluster-admin on the cluster; OCM's `NilExecutorValidating` feature gate would check that
case too (`execute-as` for `system:serviceaccount::klusterlet-work-sa`). SSP's hub policy (plan
week 5) refuses `ManifestWorkReplicaSet`s in `app-*` namespaces unless their executor is
`ssp-app-<application>`.
