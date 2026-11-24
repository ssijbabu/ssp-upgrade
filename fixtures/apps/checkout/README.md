# checkout (fixture application repository)

The `checkout` team's repository, as in the KEP: source code (none here) and `deploy/`, which Flux on
the hub applies into `app-checkout` only (the Application's `spec.repository`).

| Path | Contents |
|---|---|
| `deploy/components/` | One file per component: `Component` and `Workload` (`kubectl ssp scaffold component`) |
| `deploy/bindings/dv/` | `ReleaseBinding`s for `dv`: follow each component's latest release |
| `deploy/bindings/te/` | `ReleaseBinding`s for `te`: pin a release (promotion, plan week 9) |

`hack/app-repo.sh checkout` creates it in the local Gitea.
