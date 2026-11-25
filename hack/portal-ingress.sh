#!/usr/bin/env bash
# The host's way into the portal on a local hub: http://localhost:7080 (np) or
# http://127.0.0.1:7081 (SSP_STACK=pr; another host name, so the two portals keep separate
# sign-in cookies) -> node port 30780
# (the portal Module's service.nodePort). New hubs map the port in kind (hack/kind-hub.yaml);
# a hub created before that gets a small forwarder container on the kind network instead, the way
# Cluster API's Docker provider fronts each cluster's API server. Rerunning it is safe.
#   hack/portal-ingress.sh            hack/portal-ingress.sh --remove
source "$(dirname "$0")/lib.sh"
need docker
name="${HUB_CLUSTER}-portal-ingress"
port=7080; [[ $STACK == pr ]] && port=7081   # the portal chart's localPorts
if [[ ${1:-} == --remove ]]; then
  docker rm -f "$name" >/dev/null 2>&1 || true
  log "Removed $name"
  exit 0
fi
if docker port "${HUB_CLUSTER}-control-plane" 30780/tcp >/dev/null 2>&1; then
  log "The hub maps the portal itself: http://localhost:${port}"
  exit 0
fi
if ! docker ps --format '{{.Names}}' | grep -qx "$name"; then
  docker rm -f "$name" >/dev/null 2>&1 || true
  docker run -d --name "$name" --restart unless-stopped --network kind \
    -p "127.0.0.1:${port}:${port}" alpine/socat:1.8.0.3 \
    "TCP-LISTEN:${port},fork,reuseaddr" "TCP:${HUB_HOST}:30780" >/dev/null
fi
host=localhost; [[ $STACK == pr ]] && host=127.0.0.1
log "Portal: http://${host}:${port} (sign in as guest)"
