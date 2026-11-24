# Performance baseline

Plan week 8, days 39 and 40. Measured with `hack/perf-baseline.sh [N]` on the local hub; rerun it
after changes to the controllers or the template engine and add a row.

**Machine:** 12 CPUs, 61 GB, one kind hub (`hub`) and three Cluster API Docker-provider clusters
(`payments-dv`, `payments-te`, `shared-te`, each one control plane and one worker), OCM v1.4.0,
SSP controllers with a 768 MiB memory limit.

**Workload:** one application (`perf`, sets `team-payments` and `shared-te`) whose repository gets
N web-service components, each with a `dv` binding (following the latest release) and a `te`
binding, in one push: 2N bindings, 3N Deployments (dv: `payments-dv`; te: `payments-te` and
`shared-te`).

| Date | Components | Bindings | Clusters | Deployments | First binding Ready | All Ready (push to available) | SSP CPU | SSP memory | Hub node memory | Releases | Replica set writes |
|---|---|---|---|---|---|---|---|---|---|---|---|
| 2026-11-22 | 50 | 100 | 3 | 150 | 68 s | **119 s** | 9.6 CPU-s | 520 MiB (no growth) | 3.6 GiB | 50 | 100 |

What the numbers say:

- **Push to available is about 2 minutes for 150 Deployments.** About a minute of that is Flux
  noticing the push and applying the repository (GitRepository interval 30 s, then
  ComponentReleases, then bindings); the rest is OCM's placement and work agents and pod start-up.
- **SSP is not the bottleneck:** under 10 CPU-seconds for 50 releases and 100 renders and
  deliveries, and its memory did not grow. Exactly one replica set write per binding: no update
  storms (the render-hash check, plan week 7).
- **Not measured: 10 clusters.** The plan asks for 10 clusters × 50 components; this machine runs
  3 real clusters. SSP's work is per binding, not per cluster (one ManifestWorkReplicaSet per
  binding; OCM fans out), so more clusters mostly add load to OCM's work controller and the
  clusters' agents. Measure on the CI or a bigger machine before alpha (plan week 16).

## Findings

- **OCM v1.4.0 can create two ManifestWorks for one cluster** from one ManifestWorkReplicaSet
  under load (2–3 of 150 in each run). Both apply the same objects. Fixed upstream after the
  release (open-cluster-management-io/ocm#1781, "keep one ManifestWork per cluster and placement
  in MWRS"). SSP reports such a cluster once, with the worse of the two states, and says so in the
  cluster's message. Remove the workaround once SSP moves to an OCM release with the fix.
- **Stopping a Docker-provider cluster's containers changes their IP addresses.** If the load
  balancer comes back on another address, the cluster's API endpoint points at the wrong
  container and the cluster stays unavailable. Start the load balancer first (it takes the lowest
  free address). Not an issue for real clusters.
