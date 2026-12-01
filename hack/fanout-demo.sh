#!/usr/bin/env bash
# Plan week 4 exit check: a hand-written ManifestWorkReplicaSet, applied by Flux from fleet (np/),
# runs nginx on two SSP-provisioned clusters (payments-dv and payments-te).
#   hack/fanout-demo.sh            commit np/demo/fanout-nginx to fleet and wait for nginx
#   hack/fanout-demo.sh --delete   remove it from Git and wait until nginx is gone
# Commits go through Gitea's API, which signs them (ADR-015). Needs the hub from hack/kind-up.sh and
# the clusters from hack/dev-clusters.sh.
source "$(dirname "$0")/lib.sh"
need python3 kubectl clusterctl
set -a; source "$ROOT/.local/gitea.env"; GITEA_ORG=${GITEA_ORG}; set +a
clusters=(payments-dv payments-te)
demo=np/demo/fanout-nginx
commit() { "$ROOT/hack/gitea-commit.py" fleet "$@" >/dev/null; }

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
files=()
for f in "$ROOT"/hack/demo/fanout-nginx/*; do files+=("$(basename "$f")"); done
if [[ ${1:-} == --delete ]]; then
  # Keep the folder with no resources: Flux then prunes what it applied. (If the path disappeared,
  # Flux would report it missing and prune nothing.)
  printf 'apiVersion: kustomize.config.k8s.io/v1beta1\nkind: Kustomization\nresources: []\n' > "$work/kustomization.yaml"
  args=(--put "$demo/kustomization.yaml=$work/kustomization.yaml")
  for f in "${files[@]}"; do [[ $f == kustomization.yaml ]] || args+=(--delete "$demo/$f"); done
  msg="Remove the fan-out demo"
else
  args=()
  for f in "${files[@]}"; do args+=(--put "$demo/$f=$ROOT/hack/demo/fanout-nginx/$f"); done
  msg="Fan out nginx to the team-payments clusters"
fi
commit "$msg" "${args[@]}"
log "$msg (committed to fleet)"
hub apply -f "$ROOT/hack/manifests/flux-demo.yaml" >/dev/null
hub -n flux-system annotate gitrepository fleet reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null

on() { # cluster kubectl-args...
  local c=$1; shift
  [[ -f $work/$c ]] || clusterctl get kubeconfig "$c" -n "$c" --kubeconfig-context "$HUB_CONTEXT" > "$work/$c"
  kubectl --kubeconfig "$work/$c" "$@"
}

if [[ ${1:-} == --delete ]]; then
  for c in "${clusters[@]}"; do
    retry 300 bash -c "! kubectl --kubeconfig <(clusterctl get kubeconfig $c -n $c --kubeconfig-context $HUB_CONTEXT) -n fanout-demo get deploy nginx" \
      || die "nginx is still on $c"
    log "$c: nginx removed"
  done
  retry 120 bash -c "! kubectl --context $HUB_CONTEXT get mwrs -n fanout-demo nginx" || die "the ManifestWorkReplicaSet is still on the hub"
  hub delete -f "$ROOT/hack/manifests/flux-demo.yaml" --ignore-not-found >/dev/null
  commit "Remove the empty fan-out demo folder" --delete "$demo/kustomization.yaml"
  log "Fan-out demo removed"
  exit 0
fi

log "Waiting for Flux to apply np/demo/fanout-nginx"
hub -n flux-system wait kustomization/fleet-demo-fanout --for=condition=Ready --timeout=5m >/dev/null
for c in "${clusters[@]}"; do
  retry 300 hub -n "$c" get manifestwork -l work.open-cluster-management.io/manifestworkreplicaset=fanout-demo.nginx -o name \
    || die "no ManifestWork in namespace $c"
  log "$c: ManifestWork $(hub -n "$c" get manifestwork -l work.open-cluster-management.io/manifestworkreplicaset=fanout-demo.nginx -o name | cat)"
  retry 300 on "$c" -n fanout-demo rollout status deploy/nginx --timeout=5s || die "nginx is not running on $c"
  log "$c: nginx available ($(on "$c" -n fanout-demo get deploy nginx -o jsonpath='{.status.availableReplicas}' | cat) replica)"
done
hub -n fanout-demo get mwrs nginx -o jsonpath='{.status.summary}' | cat; echo
log "nginx runs on ${clusters[*]}. Remove it with: hack/fanout-demo.sh --delete"
