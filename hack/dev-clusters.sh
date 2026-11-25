#!/usr/bin/env bash
# Plan week 3, day 15: requests the development clusters the following weeks build on, by
# committing them to fleet-np in the local Gitea (as a platform engineer would merge them).
#   payments-dv, payments-te (team payments) and shared-te (several teams).
#   hack/dev-clusters.sh            request them
#   hack/dev-clusters.sh --delete   remove the requests (SSP then deletes the clusters)
# Needs about 6 GB of Docker memory on top of the hub.
source "$(dirname "$0")/lib.sh"
need git
source "$ROOT/.local/gitea.env"

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
git clone -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/fleet-np.git" "$work"
version=${KIND_NODE_IMAGE##*:}

request() {
  cat > "$work/clusters/$1.yaml" <<YAML
apiVersion: clusters.ssp.io/v1beta2
kind: KubernetesCluster
metadata:
  name: $1
spec:
  type: local-small
  team: $2
  environment: $3
  size: small
  version: $version
YAML
}

if [[ ${1:-} == --delete ]]; then
  rm -f "$work/clusters/payments-dv.yaml" "$work/clusters/payments-te.yaml" "$work/clusters/shared-te.yaml"
  msg="Remove development clusters"
else
  request payments-dv payments dv
  request payments-te payments te
  request shared-te shared te
  msg="Request development clusters payments-dv, payments-te, shared-te"
fi
git -C "$work" add -A
if git -C "$work" diff --cached --quiet; then log "nothing to change"; exit 0; fi
git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "$msg"
git -C "$work" push -q origin main
kubectl --context "$HUB_CONTEXT" -n flux-system annotate gitrepository fleet-np reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
log "$msg. Watch with: kubectl --context $HUB_CONTEXT get kubernetesclusters -w"
