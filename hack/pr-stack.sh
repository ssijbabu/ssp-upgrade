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

# The np hub's read-only view of production (the production-stack module's ProductionLink):
# the production hub by its node's in-network address, and Gitea for release exports, as the
# developer opens them (an Operator approves).
log "Linking the np hub to production (ProductionLink production)"
np=kind-hub
ns=ssp-module-production-stack
source "$ROOT/.local/gitea.env"
kind get kubeconfig --internal --name "$HUB_CLUSTER" > "$ROOT/.local/production-hub.kubeconfig"
kubectl --context "$np" create namespace "$ns" --dry-run=client -o yaml | kubectl --context "$np" apply -f - >/dev/null
kubectl --context "$np" -n "$ns" create secret generic production-hub \
  --from-file=value="$ROOT/.local/production-hub.kubeconfig" --dry-run=client -o yaml | kubectl --context "$np" apply -f - >/dev/null
rm -f "$ROOT/.local/production-hub.kubeconfig"
kubectl --context "$np" -n "$ns" create secret generic production-git --from-literal=token="$GITEA_DEVELOPER_TOKEN" \
  --dry-run=client -o yaml | kubectl --context "$np" apply -f - >/dev/null
kubectl --context "$np" apply -f - >/dev/null <<YAML
apiVersion: production.ssp.io/v1
kind: ProductionLink
metadata: {name: production}
spec:
  environment: pr
  hub: {kubeconfigSecret: $ns/production-hub}
  git: {url: http://gitea-http.gitea.svc.cluster.local:3000, org: ssp, tokenSecret: $ns/production-git}
YAML
