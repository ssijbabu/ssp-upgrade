# fleet (fixture)

Local copy of the `fleet` repository (ADR-015): what runs in each stack, one folder per stack. The
non-production hub reads `np/`, the production hub reads `pr/`; each hub's Flux applies each folder
as its own `Kustomization`, as the service account `flux-fleet`, which may write only these
cluster-scoped kinds. The production hub applies only commits Gitea signed (merges, and changes made
through Gitea's API), so nobody pushes to `main` directly.

| Path | Contents | Approved by |
|---|---|---|
| `np/clusters/` | `KubernetesCluster` requests, one file per cluster | Platform engineers |
| `np/environments/` | `Environment`s `dv` and `te` | Platform engineers |
| `np/promotion-paths/` | `PromotionPath`s, for example `dv-to-te` | Platform engineers |
| `np/applications/` | `Application`s: one file per application (onboarding) | Platform engineers |
| `pr/clusters/` | `pr-build` (production builds) and the teams' production clusters | Operators or platform engineers |
| `pr/environments/` | `pr`: production, rebuilt images only, change windows | Operators or platform engineers |
| `pr/applications/` | Applications that run in production (no repository: releases come from `releases-pr`) | Operators or platform engineers |
| `pr/ssp-version.yaml` | The SSP version and export schemas production runs; `kubectl ssp release export` writes that schema | Operators or platform engineers |

Who approves which folder is `PlatformRepositories.spec.approvals` in the platform repository
(`git-hosts/`); the Git host's provider checks that the host enforces it:
`kubectl get platformrepositories default -o yaml`.

To request a cluster, add `np/clusters/<team>-<env>.yaml` in a pull request, or run:

```
kubectl ssp cluster create --type local-small --team payments --env dv --repo <checkout of fleet>
```

Exported releases do not come here: they go to `releases-pr`, production's only entry.
