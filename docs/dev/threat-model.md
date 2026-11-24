# Threat model (alpha)

For security reviewers and platform engineers. Plan week 16 (day 76): the threats to an SSP stack,
what stops each one, and what is still open. STRIDE by trust boundary.

## Assets

| Asset | Why it matters |
|---|---|
| What runs in production | Integrity and availability of every team's service |
| The hubs (np-hub, pr-hub) | They can change every cluster through OCM |
| Git repositories (`platform`, fleets, `releases-pr`, applications) | The desired state of everything |
| Trust roots (SPIRE, Fulcio, timestamp authority, add-on CA) | They decide which workloads and images are trusted |
| Team data on clusters | Confidentiality between teams |

## Trust boundaries and controls

| # | Boundary | Threat | Control | Status |
|---|---|---|---|---|
| T1 | Developer → hub | A developer changes another team's application | Team RoleBinding only in `app-<app>`; cluster-scoped kinds only from Flux (webhook, `flux-fleet`) | Done (weeks 2, 6) |
| T2 | Developer → hub | Someone bypasses Git and writes delivery objects | `ssp-app-namespace-delivery` policy: only SSP writes Placements and ManifestWorkReplicaSets, with the application's executor | Done (week 5) |
| T3 | Hub → cluster | A work writes outside its application's namespace | OCM executors: works run as `ssp-app-<app>`, limited to its namespace | Done (week 4) |
| T4 | Git → production | A release reaches production without approval | Code owners (Operators); Flux applies only commits signed by the Git host; pr-hub admits application kinds from Flux only | Done (week 12) |
| T5 | np → pr | A compromised non-production stack poisons production | No route, trust or credential between the stacks; production rebuilds from the commit | Done (week 12); no cross-stack network check in CI yet (week 18) |
| T6 | Build → cluster | A tampered or unsigned image runs | Keyless signing by the build runner's SPIFFE ID; every cluster verifies (policy-controller), tags pinned to digests | Done (week 11) for the SSP registry; other registries only warn |
| T7 | Cluster → hub | A cluster agent impersonates another cluster | OCM registration per cluster; one-hour client certificates | Done (weeks 3, 11) |
| T8 | Cluster → trust domain | A compromised cluster's SPIRE server mints other workloads' IDs (including the build runner's) | Nested servers can mint any ID in the trust domain | **Open**: give build clusters their own trust domain (ADR-008) |
| T9 | Workload → workload | Lateral movement between applications | Namespaces per application, network policies per namespace, Pod Security baseline | Partly: allowed-callers policy in week 19 |
| T10 | Secrets | Credentials leak from application namespaces | No Secrets in application namespaces (checked after every e2e class); SVIDs instead | Done (week 11) |
| T11 | Hub roots | Root keys stolen from the hub | Local: Secrets in `ssp-identity`, readable by SPIRE, Fulcio, TSA and OCM's add-on manager only | **Open** for production: Key Vault (SR-5 inventory) |
| T12 | Portal | Backstage acts with more rights than the user | Changes are pull requests reviewed in Git (one portal Gitea token locally); "Build now" creates a BuildRun with the backend's identity; logs and metrics through the observer with the `ssp-portal` viewer account | Open: impersonation of the signed-in user (ADR-003), per-user Git tokens |
| T13 | Supply chain of the platform | A platform component image is replaced | Images pinned by version; not by digest | **Open**: pin platform images by digest and verify their signatures (week 18 version updates) |
| T14 | Denial of service | A flapping object loads the hub | Per-object rate limits and back-off (week 14); OCM's own limits | Done |
| T15 | Repudiation | Who changed production? | Git history of `releases-pr` (signed merges, reviews), Kubernetes audit log on the hubs, Events on bindings | Done; audit log retention is a platform setting |

## Findings to fix (day 77)

1. **T8:** build clusters get a separate trust domain (`build.np.ssp.internal`) federated with the
   application domain; the image policy accepts only that domain. Planned for beta.
2. **T11:** root keys move to Key Vault-backed signers in the real stacks (Fulcio `kmsca`, TSA `kms`,
   SPIRE upstream authority).
3. **T13:** pin platform images by digest in `hack/update-identity.sh` and `hack/update-argo.sh`.
4. **T6:** turn `no-match-policy` to `deny` once teams use only the SSP registry (or signed external images).
