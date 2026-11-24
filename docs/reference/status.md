# Status reference

Every condition SSP's controllers set, what it means, and what to do. Conditions follow Kubernetes
conventions (`type`, `status` True/False/Unknown, `reason`, `message`, `observedGeneration`,
`lastTransitionTime`). `kubectl get <kind> <name> -o yaml` shows them; `kubectl ssp status` and
Backstage show the important ones.

## KubernetesCluster

`status.phase` is `Pending`, `Provisioning`, `Registering`, `Ready`, `Failed` or `Deleting`;
`status.message` says what is happening.

| Condition | Reasons | Means | What to do |
|---|---|---|---|
| `InfrastructureReady` | copied from Cluster API (`NotReported` until it reports) | The cluster's infrastructure (load balancer, network) exists | Wait; if it stays False, see the Cluster API cluster's conditions (`kubectl get cluster -n <name> <name> -o yaml`) |
| `ControlPlaneReady` | copied from Cluster API | The control plane machines are available | As above |
| `WorkersReady` | copied from Cluster API; `NoWorkers` | Worker machines are available (or the size has none) | As above; `kubectl get machines -n <name>` |
| `Registered` | `Available`; `NotCreated`; `NotAvailable` | OCM knows the cluster and its agent reports | `kubectl get managedcluster <name> -o yaml`: import conditions |
| `AddOnsHealthy` | `AllAvailable`; `NotAvailable` | Every add-on the cluster type lists is available | `kubectl -n <name> get managedclusteraddons` |
| `Ready` | `Ready`; the phase; `Pending`; `InvalidRequest`; `CannotRender` | Ready = all of the above | `InvalidRequest`: the request does not fit its ClusterType (fix it in Git). `CannotRender`: the provider cannot render it (tell the platform engineers) |

## Application

| Condition | Reasons | Means | What to do |
|---|---|---|---|
| `NamespaceReady` | `Created`; `NamespaceTaken`; `NameTooLong` | Hub namespace `app-<name>` and the team's RoleBinding exist | `NamespaceTaken`: another object owns `app-<name>`, pick another name. `NameTooLong`: at most 59 characters |
| `ClusterSetsBound` | `Bound`; `InvalidClusterSets` | A `ManagedClusterSetBinding` exists for every listed set | The message names sets that do not exist, are listed twice or are not valid names |
| `NamespacesRendered` | `Available`; `Applying`; `RenderFailed`; `ApplicationTypeNotFound` | The application's namespace exists on every cluster of its sets | `Applying`: wait (the message lists clusters). `RenderFailed`: the ApplicationType is broken (platform engineers) |
| `RepositoryConnected` | `NoRepository`; `Pending`; `Applied`; `NotApplied` | Flux applies the application's repository (shown, not part of Ready) | `NotApplied`: the message is Flux's, for example a file it cannot apply or a refused override |
| `Ready` | `Onboarded`; `NotReady`; `Deleting` | Onboarded when the first three are True | `Deleting` with "release bindings still exist": remove the bindings from the repository first |

## Component

| Condition | Reasons | Means | What to do |
|---|---|---|---|
| `Released` | `Released`; `Manual`; `WorkloadMissing`; `TypeNotFound`; `TraitNotFound`; `Invalid` | The latest change became a ComponentRelease (named in the message) | `WorkloadMissing`: add a Workload with `spec.component`. `Invalid`: the change does not render; the message says why (for example a web-service without endpoints). Existing releases keep running |
| `Ready` | same as `Released` | Same as `Released` | |

## ReleaseBinding

| Condition | Reasons | Means | What to do |
|---|---|---|---|
| `Rendered` | `Rendered`; `Undeployed`; `NoRelease`; `ReleaseNotFound`; `WrongComponent`; `EnvironmentNotFound`; `NoClusterSets`; `RenderFailed`; `NotInApplicationNamespace` | The release was rendered with the binding's overrides | Fix what the message names: the component has no release yet, the pinned release does not exist, the environment is unknown, the application has no bound sets |
| `Delivered` | `Delivered`; `NoClusters`; `Undeployed` | A ManifestWorkReplicaSet places it on at least one cluster (counts in the message) | `NoClusters`: no cluster of the application's sets is in this environment |
| `Available` | `Available`; `NotAvailable` | Every selected cluster runs it, fully rolled out | See `status.clusters` |
| `Ready` | `Available`; `Delivering`; `Undeployed`; or the reason of a failing condition | Available on every selected cluster (or undeployed). The message lists the clusters that are not | Flux's health check for the application waits for this |

`status.clusters[]` has one entry per selected cluster, with `state` and `message`:

| State | Means | What to do |
|---|---|---|
| `Available` | Applied, every Deployment fully rolled out | |
| `Progressing` | Not reported yet, or a rollout is under way (updated or available replicas below the desired count, or old pods still running) | Wait; if it stays, the new pods do not start: `kubectl ssp tree <binding> --app <app>`, then the pods on the cluster |
| `Degraded` | A Deployment is not available or its rollout failed (progress deadline exceeded), or the work reports Degraded | The new release does not run: fix it, or pin the previous release |
| `NotApplied` | The cluster's agent could not apply an object; the message names it | Usually a missing API on the cluster (for example HTTPRoute before the gateway add-on) or an object the application's executor may not write |
| `Unknown` | OCM cannot reach the cluster; the last report is in the message | The cluster or its agent is down: see the KubernetesCluster |

Overrides that do not fit the release (unknown fields, wrong types, trait instances the release
does not have, invalid file names or paths) are refused when the binding is applied, with the
same messages; Flux shows them on the application's Kustomization.

## Environment

| Condition | Reasons | Means |
|---|---|---|
| `Ready` | `ClustersSelected`; `NoClusters` | `status.clusters` lists the registered clusters of the environment and stack that match its selector |
