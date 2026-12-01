# Shared helpers for the hack/ scripts. Source it; do not run it.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/hack/versions.env"
export PATH="$ROOT/bin:$PATH"
# Two stacks (plan week 12): np (default) and pr, each with its own hub, trust domain and registry.
# SSP_STACK=pr selects the production hub. Git (Gitea in the np hub) is the only thing they share.
STACK="${SSP_STACK:-np}"
case "$STACK" in
  np) TRUST_DOMAIN=np.ssp.internal ;;
  pr) HUB_CLUSTER=pr-hub; TRUST_DOMAIN=pr.ssp.internal ;;
  *) printf 'SSP_STACK must be np or pr\n' >&2; exit 2 ;;
esac
HUB_CONTEXT="kind-${HUB_CLUSTER}"
# The hub node's name on the Docker network: clusters reach the hub's NodePorts through it.
HUB_HOST="${HUB_CLUSTER}-control-plane"
# Gitea runs in the np hub; the pr hub reaches it through the np hub node.
GITEA_IN_CLUSTER_URL=http://gitea-http.gitea.svc.cluster.local:3000
[[ $STACK == pr ]] && GITEA_IN_CLUSTER_URL="http://hub-control-plane:${GITEA_NODE_PORT}"

log() { printf '\033[1;34m==>\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33mwarning:\033[0m %s\n' "$*" >&2; }
die() { printf '\033[1;31merror:\033[0m %s\n' "$*" >&2; exit 1; }

need() {
  for tool in "$@"; do
    command -v "$tool" >/dev/null 2>&1 || die "$tool is not installed (run hack/tools.sh for clusteradm and clusterctl)"
  done
}

hub() { kubectl --context "$HUB_CONTEXT" "$@"; }

# Waits until a command succeeds, up to $1 seconds.
retry() {
  local timeout=$1; shift
  local start=$SECONDS
  until "$@" >/dev/null 2>&1; do
    (( SECONDS - start > timeout )) && { "$@"; return 1; }
    sleep 3
  done
}

# load_image <image> [cluster]: puts a local image on every node of a kind cluster (default the
# hub). kind load fails with Docker's containerd image store (newer CI runners); then the image is
# imported into each node's containerd directly.
load_image() {
  local image=$1 cluster=${2:-$HUB_CLUSTER} node
  kind load docker-image "$image" --name "$cluster" >/dev/null 2>&1 && return 0
  for node in $(kind get nodes --name "$cluster"); do
    docker save "$image" | docker exec -i "$node" ctr -n k8s.io images import --digests - >/dev/null ||
      die "could not load $image into $node"
  done
}
