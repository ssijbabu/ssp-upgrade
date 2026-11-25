# Hub access

Plan week 5: who may do what on the hub (KEP "Access Control"). Everything here is in
core's chart (`charts/ssp-core/templates/roles.yaml`, `app-namespace-delivery.yaml`), applied by
`hack/deploy-core.sh`. The team and Flux application roles aggregate what modules add
(`rbac.teamRules`, `rbac.applicationRules` in a module's chart).

| Group (Entra ID) | Bound to | May |
|---|---|---|
| owner groups of an `Application` | `ssp-application-team` in `app-<application>` (by SSP) | Write `Component`, `Workload`, `ReleaseBinding`; read releases, placements, replica sets and events, in that namespace only |
| `sg-platform-engineers` | `ssp-platform-engineer`, `ssp-viewer`, Kubernetes `view` | Write the cluster-scoped SSP kinds (in practice through Git); read everything except Secrets |
| `sg-sre`, `sg-operators` | `ssp-viewer`, Kubernetes `view` | Read |

Cluster requests are refused outside Git by SSP's webhook, whoever sends them.

## Delivery objects in application namespaces

A `ValidatingAdmissionPolicy` (`ssp-app-namespace-delivery`) applies to everyone, cluster admins
included, in every `app-*` namespace:

1. Only SSP (`system:serviceaccount:ssp-system:ssp-controllers`) may create, change or delete
   `Placement`s and `ManifestWorkReplicaSet`s. OCM's hub controllers may update them (finalizers)
   and Kubernetes may delete them with the namespace.
2. A `ManifestWorkReplicaSet`'s executor must be `<application>/ssp-app-<application>`.

Rule 2 matters because OCM checks `execute-as` only for `ManifestWork`s written directly: a replica
set's works are written by OCM's own controller. `ApplicationOnboardingIT` checks both rules.

## Trying it locally

kind's API server trusts the admin's client certificate; act as someone else by impersonation:

```bash
kubectl --context kind-hub auth can-i create components.ssp.io -n app-checkout --as alice --as-group sg-payments-dev   # yes
kubectl --context kind-hub auth can-i create components.ssp.io -n app-other    --as alice --as-group sg-payments-dev   # no
```

## Entra ID (stub)

On a real hub the API server authenticates people with Entra ID through Kubernetes structured
authentication. [config/auth/structured-authentication.yaml](../../config/auth/structured-authentication.yaml)
is the configuration to start from (tenant and client IDs are placeholders): group claims become
Kubernetes groups, so the bindings above apply unchanged. The plan's local Dex setup is not built:
the local hub would have to be recreated with the configuration mounted into kind's API server, and
impersonation tests the same RBAC.
