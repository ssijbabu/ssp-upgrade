# ADR-008: Workload identity with nested SPIRE, keyless image signing

- **Status:** Accepted (plan week 11). Decides KEP open question 2 (no join token; 2026-11-22).
- **Context:** [Identity overview](../dev/identity.md); SR-5 (no stored secrets in application paths)

## Decision

1. **One SPIFFE trust domain per stack** (`np.ssp.internal` locally). The hub runs the root SPIRE
   server; every cluster runs its own SPIRE server, **nested** under it, as the `ssp-spire` OCM
   add-on.
2. **Clusters attest with their OCM add-on certificate, not a join token.** OCM signs a 24-hour
   certificate for each cluster's `ssp-spire` add-on (signer `ssp.io/spire-agent`, CA
   `spire-agent-ca` on the hub) and renews it. The cluster server's sidecar agent proves it to the
   hub (`x509pop`) and gets the agent ID `spiffe://<td>/spire/agent/x509pop/cluster/<cluster>`.
   SSP's cluster controller declares the hub entry that lets that agent fetch the cluster server's
   downstream identity (a `ClusterStaticEntry` per cluster). Trust in a cluster's identity is
   therefore exactly trust in its OCM registration.
3. **Node agents attest to their cluster's server with projected service account tokens**
   (`k8s_psat`, validated in-cluster). Workloads get SVIDs through the SPIFFE CSI driver, so
   application namespaces need no `hostPath`. Every pod gets
   `spiffe://<td>/ns/<namespace>/sa/<service account>` (a `ClusterSPIFFEID`, delivered by a
   `ManifestWorkReplicaSet`: OCM add-on templates would eat its Go template braces).
4. **Builds sign keylessly.** The build's signing step gets a JWT-SVID (audience `sigstore`) for
   `spiffe://<td>/ns/ssp-builds/sa/ssp-build-runner`; Fulcio on the hub, which trusts the hub's
   SPIRE OIDC discovery document, issues a ten-minute code-signing certificate for it; a timestamp
   authority on the hub signs the time. No signing key exists. SVIDs cannot sign images directly:
   cosign and every verifier require the code-signing key usage, which SPIRE does not issue.
5. **Every cluster verifies.** The `ssp-image-policy` add-on runs the Sigstore policy-controller.
   In namespaces labelled `policy.sigstore.dev/include=true` (SSP labels every application
   namespace) an image from the SSP registry must carry a signature by the build runner's identity,
   with a certificate from SSP's Fulcio and a time from SSP's timestamp authority. Other images
   are allowed with a warning for now.
6. **Signatures use cosign's legacy format** (`.sig` next to the image), because policy-controller
   0.15 verifies Sigstore bundles only for attestations. No transparency log locally; the timestamp
   replaces it for expiry.

## Consequences

- No join token, no stored credential on any cluster for identity; the only long-lived keys are
  the roots on the hub (local: Secrets; production: Key Vault, see the
  [SR-5 inventory](../reference/sr5-inventory.md)).
- Nested servers can each mint any ID in the trust domain: a compromised cluster could mint the
  build runner's ID. Production puts build clusters in their own trust domain (or behind SPIRE
  name constraints when available) and verification accepts only that domain.
- The cosign flags SSP uses for the legacy format are deprecated; move to bundles when
  policy-controller verifies them for images.
- Root certificates are configuration: locally `hack/identity.sh` makes them and the module
  manager substitutes them into the identity add-ons (Flux did before ADR-012); production commits them to the platform repository.
