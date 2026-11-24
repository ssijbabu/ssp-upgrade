# SR-5 inventory: credentials that remain

For security reviewers. Every credential in an SSP stack after plan week 11, where it lives, and
the plan for it. SR-5: no stored secrets in application paths; platform credentials short-lived or
in Key Vault.

The end-to-end suite fails if any Secret exists in an application's hub namespace (`app-*`) or in
an application namespace on any cluster (`NoSecretsCheck`, after every test class).

| Credential | Where | Lifetime | Local stack | Production plan |
|---|---|---|---|---|
| SPIRE root key | Hub, `ssp-identity/spire-upstream-ca` | 1 year | Secret, made by `hack/identity.sh` | Key Vault (SPIRE `KeyManager`/`UpstreamAuthority` backed by a KMS) |
| Add-on certificate CA key | Hub, `ssp-identity/spire-agent-ca` | 1 year | Secret; read only by OCM's add-on manager (Role on that name) | Key Vault; OCM reads it through a CSI-mounted file or a signer in front of KMS (open) |
| Fulcio CA key | Hub, `ssp-identity/fulcio-ca` | 1 year | Secret | Fulcio `kmsca` with an Azure Key Vault key |
| Timestamp authority key | Hub, `ssp-identity/tsa-signer` | 1 year | Secret | Timestamp authority `kms` signer, Key Vault |
| Cluster SPIRE add-on certificate | Each cluster, `spire-system` | 24 hours, renewed by OCM | Secret written by the klusterlet | Same |
| OCM agent hub certificate | Each cluster, `open-cluster-management-agent/hub-kubeconfig-secret` | 1 hour (`ssp-baseline` 0.3.0) | Secret written by the klusterlet | Same |
| Cluster API admin kubeconfig | Hub, `<cluster>/<cluster>-kubeconfig` | CAPD: 1 year | Secret; OCM's importer may read only it (OQ 9) | Same, with short-lived certificates where the provider allows |
| Policy-controller webhook certificate | Each cluster, `ssp-image-policy/webhook-certs` | Rotated by the controller | Secret | Same |
| SSP webhook certificate | Hub, `ssp-system` | 24 hours (cert-manager) | Secret | Same |
| Gitea tokens and passwords | Developer machine, `.local/gitea.env` | Until rotated | File, not committed | Not in production: Git host with federation (OQ 1) |
| Workload SVIDs | Memory of each pod | 1 hour (X.509), 5 minutes (JWT) | Not stored | Same |
| Image signing keys | None | Ephemeral, per signature | Not stored | Same |

Not yet covered here (need Azure, recorded as open in STATUS): the Entra federated credential for
SPIRE's OIDC issuer, Key Vault values through the Secrets Store CSI driver, workload identity on
AKS, and image pulls without a stored pull secret on VKS (OQ 4).
