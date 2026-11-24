# Cloud cluster types (plan week 13)

Not applied by the local stack (no CAPZ, no Supervisor). A real `platform` repository adds
`cloud` to its `kustomization.yaml` once CAPZ (with workload identity, no client secret) runs on
the hub and the Supervisor access Secrets exist in `ssp-system`.

| Type | Provider | Notes |
|---|---|---|
| `aks-standard` | AKS (CAPZ, ASO managed templates) | Public API server, Azure CNI overlay |
| `aks-private` | AKS | Private API server, reached from the hub over the hybrid connection |
| `vks-small`, `vks-medium` | VKS | Created in the team's vSphere Namespace on the Supervisor |

SSP always sets `sspWorkloadIdentity`, `sspOidcIssuer` and `sspClusterName` on AKS clusters; the
ClusterClass must declare them. These files are written against the CAPZ ASO templates and have
not run against Azure yet; validate them on a test hub before use.
