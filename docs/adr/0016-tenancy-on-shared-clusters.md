# ADR-016: Team isolation on shared clusters with Capsule

- **Status:** Proposed (2026-11-30)
- **Context:** ADR-001 (team and shared clusters), ADR-005 (`app-<application>` namespaces),
  ADR-006 (delivery and executors), ADR-010 (core and modules), ADR-013 (extension sections),
  [hub access](../dev/hub-access.md)

## Context

SSP has two kinds of workload cluster (ADR-001):

- **team clusters** (`team: payments`, cluster set `team-payments`): one team owns the whole
  cluster;
- **shared clusters** (`team: shared`, cluster set `shared-<environment>`): several teams'
  applications run side by side.

Isolation today is per application namespace. Each application gets `app-<application>` on every
cluster it may run on, created by the platform-owned `ns-<application>` work and filled from its
`ApplicationType` (`standard`: executor Role, `ResourceQuota`, `LimitRange`, a default-deny and an
allow-same-namespace `NetworkPolicy`). Workloads run as `ssp-app-<application>`, limited to that
namespace (ADR-006).

On a shared cluster that leaves gaps:

- **No limit per team.** Quotas are per namespace. A team with ten applications takes ten quotas'
  worth of a shared cluster.
- **The network rules can be removed by the application itself.** The executor Role may write
  `networkpolicies`, so a release can delete `ssp-default-deny` and open the namespace to every
  other team on the cluster.
- **Nothing per team on what a namespace may use:** storage, ingress and priority classes, node
  pools, image registries.
- **SSP has no idea of a team on the cluster.** `ssp.io/team` is a label; nothing on the cluster
  groups a team's namespaces.

On a team cluster these gaps do not matter: the whole cluster is the team's, and the cluster is
the isolation.

## Decision

### 1. Capsule, on shared clusters only

SSP uses [Capsule](https://capsule.clastix.io) (CNCF Sandbox) for isolation between teams, **only
on shared clusters**: managed clusters with `ssp.io/team=shared`. Team clusters, platform clusters
(`team: platform`) and the hubs do not run Capsule.

- **Team clusters:** isolation is the cluster; the `ApplicationType` namespace objects stay as
  they are.
- **Hubs:** isolation stays Kubernetes RBAC and admission policies (ADR-005, ADR-006,
  [hub access](../dev/hub-access.md)).

### 2. A `tenancy` module

Capsule comes with a new module, `tenancy` (ADR-010: an application gets from Git to a running
workload without it, so it is not core). The module ships:

- **An add-on** `ssp-capsule` (`AddOnTemplate` with the Capsule controller, its webhooks and CRDs,
  pinned version), installed through a `ClusterManagementAddOn` whose `Placement` selects
  `ssp.io/managed=true` and `ssp.io/team=shared`. A shared cluster joins and gets Capsule; a team
  cluster never does.
- **A controller** that renders the Capsule `Tenant`s (decision 3).
- **An extension section** `spec.extensions.tenancy` on `ClusterType` (ADR-013 contract 1) for
  the tenant settings of that type's shared clusters (decision 4).

Shared cluster types list `ssp-capsule` in `spec.addOns`, so a shared cluster is `Ready` only once
Capsule runs (ADR-004 item 5). Admission refuses a `ClusterType` that makes shared clusters
without listing it, while the module is enabled.

### 3. One `Tenant` per team per shared cluster

A **tenant is a team** (`Application.spec.owner.team`). For each shared cluster, the module
renders one Capsule `Tenant` named after each team that has an application allowed on that
cluster's set. It is delivered as a platform-owned `ManifestWork` `tenant-<team>` in the cluster's
namespace (no executor, like `ns-<application>`), and removed when the team's last application
leaves the set.

```yaml
apiVersion: capsule.clastix.io/v1beta2
kind: Tenant
metadata:
  name: payments
  labels: {ssp.io/team: payments, ssp.io/managed: "true"}
spec:
  owners:
    # Creates the namespaces (ns-<application> works); gets no role in them.
    - {kind: ServiceAccount, name: system:serviceaccount:open-cluster-management-agent:klusterlet-work-sa, clusterRoles: []}
    # The team's groups (owner.groups of its applications): read only.
    - {kind: Group, name: sg-payments-dev, clusterRoles: [view]}
  resourceQuotas:
    scope: Tenant                   # one quota over all the team's namespaces on this cluster
    items:
      - hard: {requests.cpu: "16", requests.memory: 32Gi, limits.memory: 32Gi, pods: "200"}
  networkPolicies:                  # owned by Capsule: the tenant cannot change or delete them
    items:
      - podSelector: {}
        policyTypes: [Ingress]
        ingress:
          - from:
              - namespaceSelector: {matchLabels: {capsule.clastix.io/tenant: payments}}
              - namespaceSelector: {matchLabels: {ssp.io/system: "true"}}   # gateways, telemetry
  nodeSelector: {ssp.io/pool: shared}
  storageClasses:  {allowed: [standard]}
  ingressOptions:  {allowedClasses: {allowed: [ssp-gateway]}}
  priorityClasses: {allowed: [ssp-application]}
  containerRegistries: {allowed: [registry.contoso.internal]}
```

- **Namespaces join their team's tenant.** The `ns-<application>` work runs as the work agent,
  which owns every tenant on the cluster. So on shared clusters core labels the namespace
  `capsule.clastix.io/tenant: <team>`, which is how Capsule picks the tenant for an owner of
  several. The label comes from the same `owner.team` as `ssp.io/team`.
- **Owners do not get Capsule's default `admin` role.** The work agent gets none, and people get
  `view`. Deploying stays with the executor (ADR-006), and no person writes to a shared cluster.
- **Core does not know Capsule.** It adds the label through a render hook of the `tenancy` module
  on the namespace work (ADR-013 contract 6), so with the module off nothing changes.

### 4. Who decides the settings

Platform engineers set the tenant settings per `ClusterType`, in its `tenancy` extension: the
default team quota, the allowed classes, registries and node pool, and named quota sizes. A team
gets a larger size by a line in the same section (`teams: {payments: large}`), changed by pull
request in `platform` like the rest of the type.

```yaml
kind: ClusterType
metadata: {name: shared-aks}
spec:
  addOns: [ssp-baseline, ssp-capsule, ...]
  extensions:
    tenancy:
      quotaSizes:
        small: {requests.cpu: "8",  requests.memory: 16Gi, pods: "100"}
        large: {requests.cpu: "32", requests.memory: 64Gi, pods: "400"}
      defaultQuota: small
      teams: {payments: large}
      storageClasses: [standard]
      ingressClasses: [ssp-gateway]
      priorityClasses: [ssp-application]
      registries: [registry.contoso.internal]
      nodeSelector: {ssp.io/pool: shared}
```

### 5. What stays with the `ApplicationType`

The namespace objects of the `ApplicationType` still apply on every cluster, shared or not: the
executor Role, the per-namespace quota and limits, and the application's own network policies.
Capsule adds rules **above** them on shared clusters: the team's total, and network rules the
application cannot remove. Where both limit the same thing, the lower limit wins, as Kubernetes
applies every quota.

### 6. Out of scope

- **capsule-proxy.** People do not use `kubectl` against shared clusters; the portal and CLI read
  the hub. Revisit if teams get direct read access.
- **A `Team` kind.** The team stays `owner.team`; the module derives tenants from applications.
  A team object, if needed, is its own decision.
- **Which teams may use which shared cluster sets.** That stays with `Application.spec.clusterSets`
  and the cluster set bindings (ADR-006).

## Consequences

- Teams on a shared cluster cannot reach each other's pods, cannot take more than their team
  quota, and cannot use classes, nodes or registries outside the list, whatever their releases
  contain.
- Team clusters and hubs are unchanged and do not carry Capsule's webhooks.
- Capsule's webhooks sit on namespace and pod operations on shared clusters. If Capsule is down,
  namespaces and pods there cannot be created; the add-on's health makes the cluster not `Ready`,
  and the cluster's alerts say so.
- One more component to upgrade (pinned in the add-on, followed by Renovate), from a Sandbox
  project.
- A team's quota is per shared cluster, not across clusters.

### Migration

1. Spike on a local shared cluster: Capsule assigns namespaces created by the work agent through
   the tenant label, and adopts existing namespaces once labelled. Change this decision if not.
2. Add the `tenancy` module (add-on, controller, `ClusterType` extension, render hook) and list
   `ssp-capsule` on shared cluster types.
3. Existing shared clusters get Capsule with the next add-on rollout; their namespaces are
   labelled and join their tenants without being recreated.

## Alternatives considered

- **Capsule on every cluster.** On a team cluster all namespaces belong to one team, so a tenant
  adds a webhook and nothing else.
- **Capsule on the hub.** The hub's isolation is application namespaces with RBAC and admission
  policies; tenants there would duplicate it.
- **SSP renders the rules itself** (team-wide quota and protected network policies in the
  `ApplicationType`). Kubernetes has no quota over several namespaces, and keeping the executor
  from deleting a policy would need SSP's own admission policy per kind; Capsule does both.
- **kcp.** Separates the API, not workloads on shared clusters, and would mean rebuilding the hub.
- **vCluster** (not CNCF): a virtual cluster per team on a shared cluster. Stronger separation,
  but a control plane per team per cluster and a different delivery target for OCM.

## Open questions

1. **System namespaces that tenants must reach** (gateways, telemetry): the label
   `ssp.io/system` above, or a list per module.
2. **Quota across shared clusters** (a team's total in an environment), if teams spread over
   several shared clusters.
3. **Applications owned by more than one team**: today `owner.team` is one team, so each
   namespace has one tenant.
