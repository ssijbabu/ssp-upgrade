# SRE runbook

For the SREs who run the hubs and the fleet (plan weeks 14 onwards).

## Health at a glance

SSP exports fleet gauges on `http://ssp-controllers.ssp-system:8080/q/metrics`:

| Metric | Meaning | Alert when |
|---|---|---|
| `ssp_clusters{phase}` | KubernetesClusters by phase | any `Failed` for 15 min |
| `ssp_managed_clusters{available}` | OCM's view of each cluster | `available="false"` > 0 for 10 min |
| `ssp_addons{addon,available}` | Add-on health per add-on | `available="false"` > 0 for 15 min |
| `ssp_release_bindings{environment,state}` | Bindings ready, waiting (change window/rebuild) or not ready | `not_ready` in `pr` for 15 min |
| `operator_sdk_reconciliations_*` | Reconcile counts, failures and durations (operator SDK) | failure rate rising |

Every controller retries with back-off (2 s up to 5 min) and handles one object at most ten times
in ten seconds. Kubernetes Events on bindings and builds say what SSP did (`kubectl describe`).

## A cluster is Unknown

1. `kubectl get managedcluster <name>`: is OCM's lease renewed?
2. If not, check the cluster's load balancer and nodes (local: start the `-lb` container first).
3. Bindings show the cluster as `Unknown` until it is back; nothing is redeployed elsewhere.

## A binding is not Ready

`kubectl ssp status <component> --app <app>` shows the state per cluster. `NotApplied` names the
refused object and the reason (image policy, quota, admission). `Degraded` means the Deployment
cannot roll out; check its pods on the cluster.

## SSP itself

- Two replicas; the controllers run on the leader (`ssp-controllers` Lease), webhooks on both.
- Upgrades: run `hack/upgrade-check.sh` in non-production first; it fails if any delivery changed.
- Webhook certificates renew daily (cert-manager); no restart is needed.

## OCM agent certificates

They live one hour (`ssp-baseline`). A cluster that was off for more than an hour cannot renew its
certificate: re-import it (see the cluster lifecycle guide) or run `hack/short-lived-certs.sh`
after the bootstrap has been restored.

## Removing a cluster from SSP (plan week 19)

1. Move its applications away: remove the cluster's set from their `clusterSets`, or wait until
   no binding places anything there. SSP refuses to delete a cluster that still has applications
   placed on it, and says which.
2. Delete the cluster's file from the `fleet` repository (`np/clusters/` or `pr/clusters/`) in a pull request.
3. SSP takes the cluster out of OCM while it can still clean up, deletes the Cluster API cluster,
   cleans up works OCM could not remove, deletes the hub namespace and the cluster's SPIRE entry.
4. Check: no `ManagedCluster`, no namespace, no `ClusterStaticEntry cluster-<name>-spire-server`.

To detach a cluster without deleting its machines (handing it to another platform), use
`clusteradm unjoin` on the cluster, then delete its `ManagedCluster` and remove the
`KubernetesCluster` from Git with the finalizer removed by a platform engineer. Record it.

## Upgrading OCM

Rehearse first in kind: `hack/ocm-upgrade-rehearsal.sh <version>`. It fails if any delivery
changes. Then upgrade the np hub, wait a day, then the pr hub, with Operator approval.

## Alerts and incidents (plan week 23)

- Alerts arrive in the SRE channel, grouped by alert, application and environment.
- An incident is an `Incident` event on the binding. Start there:
  - `kubectl ssp status <component> --app <app>`
  - `kubectl ssp logs <component> --app <app> --env <env>`
- To silence an alert, use Alertmanager silences. Do not edit the team's rules; ask the team to
  change them in their repository.
- Turn incidents on or off per environment with `spec.alerting.incidents` (fleet repository).

## Modules

* Each module runs in `ssp-module-<name>` (one Deployment `ssp-<name>`); logs: `kubectl -n ssp-module-<name> logs deploy/ssp-<name>`.
* A release binding that is not Rendered with reason `ModuleUnavailable` names the module whose render hook did not answer; its failure policy is `Fail`. Fix the module, or set the hook's `failurePolicy: Ignore` in a new module version.
* Alerts come from the alerts module (rules from the `alert-rules` trait and modules' `observability.alertRules`), incidents from its Alertmanager receiver; logs and metrics from the observability module's API.
* `kubectl ssp run` lists the commands of the enabled modules.
