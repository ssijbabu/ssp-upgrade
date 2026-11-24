# Promoting a component

For application teams. A release moves from `dv` to `te` by a pull request to your repository that
pins it in the `te` binding. SSP accepts the binding only for a release that runs, Ready, in `dv`.

## The rule

The platform's `PromotionPath`s (in `fleet-np/promotion-paths/`) say which environment leads to
which: `dv-to-te` means `te` takes releases from `dv`. For a binding to an environment a path leads
to, SSP's admission webhook requires:

1. a pinned release (`spec.release`); following the latest release is only for environments no
   path leads to (`dv`);
2. that release running, Ready, in a source environment (a `dv` binding whose status shows it).

The check applies to every writer, Flux included, when a binding is created or its release
changes. Changing only a `te` binding's overrides is not checked again.

## Promote

```
kubectl ssp promote checkout-api --app checkout --from dv --to te --repo <checkout of your repository>
```

It reads the release that is Ready in `dv`, writes (or changes only `spec.release` in)
`deploy/bindings/te/checkout-api.yaml`, and opens a pull request with your own Git login (`gh` for
GitHub; `GITEA_TOKEN` for the local Gitea). In Backstage, the **Promote to te** button on the
component's page does the same. When the pull request is merged, Flux applies it and the release
rolls out to the `te` clusters.

If `dv` is not healthy, both refuse, and so would the webhook: "release checkout-api-8bca9423d5
cannot be promoted to te: it is not healthy in dv (checkout-api-dv: payments-dv Progressing: ...)".
A binding refused from Git shows on your application's Flux Kustomization
(`kubectl -n app-checkout get kustomization application`) and on the application's page; the last
accepted binding keeps running.

**A refused binding blocks the whole repository:** Flux applies `deploy/` as one unit, so
until the refused file is fixed or removed, no other change in your repository is applied either.
Promote through `kubectl ssp promote` or Backstage, which check first, rather than editing the file
by hand.

## Rolling out to several clusters

`te` usually has several clusters (your team's and the shared one). To update them one at a time:

```yaml
spec:
  rollout:
    type: Progressive
    progressive: {maxConcurrency: 1}
```

OCM starts the next cluster only when the previous one's work is available.

## Rolling back

Pin the previous release in the `te` binding (`kubectl ssp history checkout-api --app checkout`
lists them) and merge. A rollback is a promotion: the older release must still be Ready in `dv`
for the webhook to accept it, so roll `dv` back first, or revert the change that broke it.

## History

```
kubectl ssp history checkout-api --app checkout
SINCE                  ENV   RELEASE                   BINDING
2026-11-22T07:10:31Z   te    checkout-api-8bca9423d5   current   checkout-api-te
2026-11-22T06:21:10Z   dv    checkout-api-8bca9423d5   current (follows latest)   checkout-api-dv
```

Each binding keeps its last 20 releases with the time it started to run each.

## Production

Promotion to `pr` crosses stacks and needs Operator approval (plan week 12):
`kubectl ssp release export` writes the release and its evidence to `releases-pr`.
