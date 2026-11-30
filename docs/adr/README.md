# Architecture decision records

| ADR | Decision | Status |
|---|---|---|
| [001](0001-cluster-provisioning-api.md) | Cluster provisioning API: `ClusterType` and `KubernetesCluster`, rendered to Cluster API | Accepted |
| [002](0002-hub-layout.md) | One hub runs OCM, Cluster API, Flux and SSP | Accepted |
| [003](0003-interfaces-and-portal-sign-in.md) | Interfaces and portal sign-in | Accepted |
| [004](0004-cluster-registration.md) | Registering clusters with OCM, and deleting them | Accepted |
| [005](0005-application-api.md) | Application API: kinds, scope, OpenChoreo shapes, validation | Accepted |
| [006](0006-application-delivery.md) | Application delivery through `ManifestWorkReplicaSet` and executors | Accepted |
| [007](0007-template-engine.md) | Template engine on `cel-java` (OQ 3) | Accepted |
| [008](0008-workload-identity-and-signing.md) | Workload identity with nested SPIRE; keyless image signing and verification | Accepted |
| [009](0009-production-stack.md) | The production stack and its only entry (`releases-pr`) | Accepted |
| [015](0015-git-host-contract.md) | Git host contract (providers per host, several hosts at once), and one fleet repository | Proposed |
| [016](0016-tenancy-on-shared-clusters.md) | Team isolation on shared clusters with Capsule (shared clusters only) | Proposed |
