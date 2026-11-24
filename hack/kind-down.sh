#!/usr/bin/env bash
# Deletes the local hub and every local cluster the Docker provider created for it.
source "$(dirname "$0")/lib.sh"
need kind docker

if kind get clusters | grep -qx "$HUB_CLUSTER"; then
  # Cluster API's Docker provider labels the containers it creates with the cluster name; delete
  # the clusters first so their containers go too.
  if kubectl --context "$HUB_CONTEXT" get clusters.cluster.x-k8s.io -A >/dev/null 2>&1; then
    log "Deleting local clusters"
    kubectl --context "$HUB_CONTEXT" delete clusters.cluster.x-k8s.io -A --all --wait --timeout=300s || warn "some clusters did not delete cleanly"
  fi
  log "Deleting kind cluster $HUB_CLUSTER"
  kind delete cluster --name "$HUB_CLUSTER"
fi

others=$(docker ps -a --format '{{.Names}}' | grep -E -- '-(md-0|lb|.*-control-plane)' | grep -v '^hub-' || true)
if [[ -n $others ]]; then
  warn "containers that look like local clusters are still running:"
  echo "$others" >&2
  warn "remove them with: docker rm -f <name>"
fi
rm -f "$ROOT/.local/gitea.env"
log "Done"
