#!/usr/bin/env bash
# Plan week 4 exit check: a hand-written ManifestWorkReplicaSet, applied by Flux from fleet-np,
# runs nginx on two SSP-provisioned clusters (payments-dv and payments-te).
#   hack/fanout-demo.sh            commit demo/fanout-nginx to fleet-np and wait for nginx
#   hack/fanout-demo.sh --delete   remove it from Git and wait until nginx is gone
# Needs the hub from hack/kind-up.sh and the clusters from hack/dev-clusters.sh.
source "$(dirname "$0")/lib.sh"
need git kubectl clusterctl
source "$ROOT/.local/gitea.env"
clusters=(payments-dv payments-te)

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
git clone -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/fleet-np.git" "$work/repo"
if [[ ${1:-} == --delete ]]; then
  # Keep the folder with no resources: Flux then prunes what it applied. (If the path disappeared,
  # Flux would report it missing and prune nothing.)
  mkdir -p "$work/repo/demo/fanout-nginx"
  find "$work/repo/demo/fanout-nginx" -type f -delete
  printf 'apiVersion: kustomize.config.k8s.io/v1beta1\nkind: Kustomization\nresources: []\n' \
    > "$work/repo/demo/fanout-nginx/kustomization.yaml"
  msg="Remove the fan-out demo"
else
  mkdir -p "$work/repo/demo"
  rsync -a --delete "$ROOT/hack/demo/fanout-nginx/" "$work/repo/demo/fanout-nginx/"
  msg="Fan out nginx to the team-payments clusters"
fi
git -C "$work/repo" add -A
if ! git -C "$work/repo" diff --cached --quiet; then
  git -C "$work/repo" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "$msg"
  git -C "$work/repo" push -q origin main
  log "$msg (pushed to fleet-np)"
fi
hub apply -f "$ROOT/hack/manifests/flux-demo.yaml" >/dev/null
hub -n flux-system annotate gitrepository fleet-np reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null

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
  rm -rf "$work/repo/demo"
  git -C "$work/repo" add -A
  git -C "$work/repo" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "Remove the empty fan-out demo folder"
  git -C "$work/repo" push -q origin main
  log "Fan-out demo removed"
  exit 0
fi

log "Waiting for Flux to apply demo/fanout-nginx"
hub -n flux-system wait kustomization/fleet-np-demo-fanout --for=condition=Ready --timeout=5m >/dev/null
for c in "${clusters[@]}"; do
  retry 300 hub -n "$c" get manifestwork -l work.open-cluster-management.io/manifestworkreplicaset=fanout-demo.nginx -o name \
    || die "no ManifestWork in namespace $c"
  log "$c: ManifestWork $(hub -n "$c" get manifestwork -l work.open-cluster-management.io/manifestworkreplicaset=fanout-demo.nginx -o name | cat)"
  retry 300 on "$c" -n fanout-demo rollout status deploy/nginx --timeout=5s || die "nginx is not running on $c"
  log "$c: nginx available ($(on "$c" -n fanout-demo get deploy nginx -o jsonpath='{.status.availableReplicas}' | cat) replica)"
done
hub -n fanout-demo get mwrs nginx -o jsonpath='{.status.summary}' | cat; echo
log "nginx runs on ${clusters[*]}. Remove it with: hack/fanout-demo.sh --delete"
