#!/usr/bin/env bash
# Finishes the production hub (plan week 12; run by SSP_STACK=pr hack/kind-up.sh): waits for Flux
# to apply fleet-pr, after which SSP provisions pr-build and payments-pr, and shows the state.
# Releases arrive only through releases-pr: kubectl ssp release export on the np hub, an
# Operator's approval in Gitea, then Flux here.
SSP_STACK=pr
source "$(dirname "$0")/lib.sh"
need kubectl
log "Waiting for Flux to apply fleet-pr"
for k in fleet-pr-clusters fleet-pr-environments fleet-pr-applications; do
  hub wait -n flux-system "kustomization/$k" --for=condition=Ready --timeout=10m >/dev/null
done
log "Production clusters (SSP provisions them; Ready in a few minutes):"
hub get kubernetesclusters
hub -n flux-system get gitrepository releases-pr
