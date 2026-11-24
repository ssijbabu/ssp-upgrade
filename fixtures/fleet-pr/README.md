# fleet-pr (fixture)

Local copy of the `fleet-pr` repository: the production stack's clusters, environment and
applications (plan week 12). Flux on `pr-hub` applies each folder, as `flux-fleet`. Every change
needs an Operator's approval (code owners) as well as a platform engineer's.

| Path | Contents |
|---|---|
| `clusters/` | `pr-build` (production builds) and the teams' production clusters |
| `environments/` | `pr`: production, rebuilt images only, change windows |
| `applications/` | Applications that run in production (no repository: releases come from `releases-pr`) |
| `ssp-version.yaml` | The SSP version and export schemas production runs; `kubectl ssp release export` writes that schema |
