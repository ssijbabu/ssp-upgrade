# Production stack (local)

For platform engineers. Running the second stack on one machine (plan week 12).

```
hack/kind-up.sh                 # the np hub first: its Gitea holds every repository
SSP_STACK=pr hack/kind-up.sh    # pr-hub: OCM, Cluster API, Flux, SPIRE (pr.ssp.internal), registry, SSP
```

`SSP_STACK=pr` switches every hack script to `pr-hub` (context `kind-pr-hub`), the trust domain
`pr.ssp.internal` and the registry on `pr-hub-control-plane:30500`. `hack/gitea-pr.sh` (run by
`hack/gitea.sh`) creates `fleet-pr` and `releases-pr`, the `operators` team with the user `operator`
(token in `.local/gitea.env`), branch protection and Gitea's merge-signing key. Flux on `pr-hub`
then provisions `pr-build` and `payments-pr` from `fleet-pr`.

Per-stack values reach the modules' add-ons through the module manager: `hack/identity.sh` writes
`flux-system/ssp-trust-roots` with `SSP_HUB_HOST`, `SSP_TRUST_DOMAIN` and the roots, and the module
manager substitutes them (`${SSP_*}`) when it installs an add-on; a variable the stack does not
define stops the install with a message naming it.

End-to-end: `./mvnw -Pe2e verify -pl e2e -am -De2e.groups=stack-pr` (`ProductionIT`).

## Isolation review (day 60)

| Between the stacks | Local | Production |
|---|---|---|
| Network route | Both hubs and their clusters are on Docker's `kind` network; only Gitea's NodePort is used across | No route; each stack reaches only the Git host |
| Trust | Separate SPIRE roots, Fulcio and timestamp authorities; each cluster's policy trusts only its own stack | Same |
| Credentials | None crosses; the pr hub reads Git anonymously | Flux authenticates to the Git host with its own workload identity (OQ 1) |
| Artifacts | None: production rebuilds the commit on `pr-build` into its own registry | Same |

The one shared thing is Git, as SR-3 intends.
