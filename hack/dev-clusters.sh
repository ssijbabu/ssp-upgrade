#!/usr/bin/env bash
# Plan week 3, day 15: requests the development clusters the following weeks build on, by
# committing them to fleet (np/clusters/) in the local Gitea (as a platform engineer would merge
# them). The commit goes through Gitea's API, which signs it (ADR-015).
#   payments-dv, payments-te (team payments) and shared-te (several teams).
#   hack/dev-clusters.sh            request them
#   hack/dev-clusters.sh --delete   remove the requests (SSP then deletes the clusters)
# Needs about 6 GB of Docker memory on top of the hub.
source "$(dirname "$0")/lib.sh"
need python3
set -a; source "$ROOT/.local/gitea.env"; GITEA_ORG=${GITEA_ORG}; set +a

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
version=${KIND_NODE_IMAGE##*:}
args=()
request() {
  cat > "$work/$1.yaml" <<YAML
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
  args+=(--put "np/clusters/$1.yaml=$work/$1.yaml")
}

if [[ ${1:-} == --delete ]]; then
  args=(--delete np/clusters/payments-dv.yaml --delete np/clusters/payments-te.yaml --delete np/clusters/shared-te.yaml)
  msg="Remove development clusters"
else
  request payments-dv payments dv
  request payments-te payments te
  request shared-te shared te
  msg="Request development clusters payments-dv, payments-te, shared-te"
fi
"$ROOT/hack/gitea-commit.py" fleet "$msg" "${args[@]}"
kubectl --context "$HUB_CONTEXT" -n flux-system annotate gitrepository fleet reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
log "$msg. Watch with: kubectl --context $HUB_CONTEXT get kubernetesclusters -w"
