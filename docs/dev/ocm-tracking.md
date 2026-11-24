# Tracking OCM releases (plan weeks 17, 22, 23, 24)

For platform engineers. What SSP needs from upstream OCM, and where it stands.

| Need | Why | Status (2026-11-22) |
|---|---|---|
| Klusterlet registration with SPIFFE identities (SVID instead of a bootstrap token) | KEP SR-5: no bootstrap credential at all | Not in v1.4.0. SSP uses render-auto import (short-lived service account token) and one-hour client certificates meanwhile |
| Fix for duplicate ManifestWorks from a ManifestWorkReplicaSet under load (ocm#1781) | SSP merges duplicates per cluster | Fixed after v1.4.0; remove `mergeByCluster` when SSP moves to the next release |
| Importer for clusters whose Cluster API objects are not on the hub (VKS) | VKS import without `clusteradm join` | Not available; SSP copies the kubeconfig and documents the join |
| Template add-ons that do not replace unknown `{{ }}` | ClusterSPIFFEID inside an add-on | Not available; delivered by ManifestWorkReplicaSet |

On each OCM release: read the changelog for these, try it in kind with `hack/kind-up.sh`
(`CLUSTERADM_VERSION` in `hack/versions.env`), run the `pr` suite, and update this table.
