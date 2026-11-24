# ADR-002: Hub layout

- **Status:** Accepted (plan week 1, day 5)

## Decision

Each stack's hub runs, in one cluster:

| Component | Why on the hub |
|---|---|
| OCM hub (`cluster-manager`) with `ClusterImporter` and `ManifestWorkReplicaSet` enabled | The importer only sees Cluster API clusters on the hub it runs on |
| Cluster API core, kubeadm providers and the infrastructure provider (Docker locally, CAPZ later) | Same reason; and the cluster's kubeconfig Secret stays on the hub |
| cert-manager | Installed with Cluster API; also issues the SSP webhook certificate |
| Flux (source, kustomize, notification controllers) | Applies `platform` and `fleet-np` |
| SSP controllers and webhook | Next to the objects they reconcile |

Locally, the hub is a kind cluster with the Docker socket mounted, and Gitea stands in for the Git host. Flux applies each repository as its own service account: `flux-platform` for `platform`, `flux-fleet` for `fleet-np/clusters`. The webhook accepts cluster requests only from `flux-fleet` and from SSP itself.

The hub is created outside SSP (kind locally; existing tooling in shared environments).

## Consequences

- One failure domain per stack. Hub backup and restore (week 16) must cover Cluster API objects as well as Git and SPIRE.
- Cluster API's per-cluster kubeconfig Secrets live on the hub (KEP open question 9).
- `flux-platform` has cluster-admin locally; week 5 narrows it.
