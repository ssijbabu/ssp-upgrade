# fleet-np (fixture)

Local copy of the `fleet-np` repository: what runs in the non-production stack. Flux on the hub applies each folder as its own `Kustomization`, as the service account `flux-fleet`, which may write only these cluster-scoped kinds.

| Path | Contents | Owners |
|---|---|---|
| `clusters/` | `KubernetesCluster` requests, one file per cluster | Platform engineers review every request |
| `environments/` | `Environment`s `dv` and `te` | Platform engineers |
| `promotion-paths/` | `PromotionPath`s, for example `dv-to-te` | Platform engineers |
| `applications/` | `Application`s: one file per application (onboarding) | Platform engineers review every request |

To request a cluster, add `clusters/<team>-<env>.yaml` in a pull request, or run:

```
kubectl ssp cluster create --type local-small --team payments --env dv --repo <checkout of fleet-np>
```
