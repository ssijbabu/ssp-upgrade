#!/usr/bin/env bash
# One-off move of running local hubs to ADR-015's layout (migration steps 1 and 2), idempotent:
#   1. Gitea: the fleet repository from what fleet-np and fleet-pr hold now (np/ and pr/, so cluster
#      requests merged since the fixtures stay), then hack/gitea-repos.sh (the ssp-bot user, the labs
#      organisation, teams, approval rules, a signed head).
#   2. Each hub: the Git provider's token, Flux's tenants, and the hand-over from the old
#      Kustomizations to the new ones without pruning: prune off on the old ones, the new ones
#      applied (they adopt the same objects), then the old ones and their sources deleted.
#   3. fleet-np and fleet-pr archived (read-only) in Gitea.
# Core, the modules (git-gitea) and the platform repository's git-hosts/ go first (README.md).
source "$(dirname "$0")/lib.sh"
need kubectl git curl python3 rsync
source "$ROOT/.local/gitea.env"
api="http://localhost:${GITEA_HOST_PORT}/api/v1"
call() { curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" -H 'Content-Type: application/json' "$@"; }
exists() { curl -fs -o /dev/null -H "Authorization: token $GITEA_ADMIN_TOKEN" "$1"; }
push_url() { echo "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/$1.git"; }

# ---- 1. Gitea ------------------------------------------------------------------------------------
if ! exists "$api/repos/${GITEA_ORG}/fleet"; then
  exists "$api/repos/${GITEA_ORG}/fleet-np" || die "neither fleet nor fleet-np in Gitea"
  log "Creating fleet from fleet-np (np/) and fleet-pr (pr/)"
  work=$(mktemp -d)
  git clone -q "$(push_url fleet-np)" "$work/fleet-np"
  git clone -q "$(push_url fleet-pr)" "$work/fleet-pr"
  mkdir -p "$work/fleet/np" "$work/fleet/pr"
  for s in np pr; do
    rsync -a --exclude .git --exclude CODEOWNERS --exclude README.md --exclude .signed "$work/fleet-$s/" "$work/fleet/$s/"
  done
  cp "$ROOT/fixtures/fleet/README.md" "$ROOT/fixtures/fleet/CODEOWNERS" "$work/fleet/"
  cp "$ROOT/fixtures/fleet/np/clusters/README.md" "$work/fleet/np/clusters/README.md" 2>/dev/null || true
  call -X POST "$api/orgs/${GITEA_ORG}/repos" -d '{"name": "fleet", "private": false, "default_branch": "main"}' >/dev/null
  git -C "$work/fleet" init -q -b main
  git -C "$work/fleet" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" add -A
  git -C "$work/fleet" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" \
    commit -q -m "fleet: fleet-np as np/ and fleet-pr as pr/ (ADR-015)"
  git -C "$work/fleet" push -q "$(push_url fleet)" main
  rm -rf "$work"
fi
"$ROOT/hack/gitea-repos.sh"

# ---- 2. Each hub ---------------------------------------------------------------------------------
handover() { # stack
  local ctx old_prefix old_source
  if [[ $1 == np ]]; then ctx=kind-hub; old_prefix=fleet-np-; old_source=fleet-np
  else ctx=kind-pr-hub; old_prefix=fleet-pr-; old_source=fleet-pr; fi
  kubectl config get-contexts "$ctx" >/dev/null 2>&1 || { warn "no $ctx: skipped"; return 0; }
  log "Hub $ctx: Git host token, Flux tenants"
  SSP_STACK=$1 "$ROOT/hack/git-hosts.sh"
  kubectl --context "$ctx" apply -f "$ROOT/hack/manifests/flux-tenants.yaml" >/dev/null
  local old
  old=$(kubectl --context "$ctx" -n flux-system get kustomizations -o name | grep "/${old_prefix}" || true)
  for k in $old; do
    kubectl --context "$ctx" -n flux-system patch "$k" --type merge -p '{"spec":{"prune":false}}' >/dev/null
  done
  log "Hub $ctx: Flux reads fleet/$1/"
  if [[ $1 == np ]]; then
    kubectl --context "$ctx" apply -f "$ROOT/hack/manifests/flux-sources.yaml" >/dev/null
    kubectl --context "$ctx" -n flux-system delete alert fleet-np-commit-status --ignore-not-found >/dev/null
    kubectl --context "$ctx" -n flux-system delete provider.notification.toolkit.fluxcd.io gitea-fleet-np --ignore-not-found >/dev/null
    kubectl --context "$ctx" apply -f "$ROOT/hack/manifests/flux-notifications.yaml" >/dev/null
  else
    sed "s|@GITEA@|http://hub-control-plane:${GITEA_NODE_PORT}|g" "$ROOT/hack/manifests/flux-sources-pr.yaml" \
      | kubectl --context "$ctx" apply -f - >/dev/null
  fi
  kubectl --context "$ctx" -n flux-system annotate gitrepository fleet reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
  for k in $(kubectl --context "$ctx" -n flux-system get kustomizations -o name | grep '/fleet-' | grep -v "/${old_prefix}"); do
    kubectl --context "$ctx" -n flux-system wait "$k" --for=condition=Ready --timeout=5m >/dev/null \
      || die "$k is not Ready: kubectl --context $ctx -n flux-system describe $k (the old Kustomizations still exist, with prune off)"
  done
  for k in $old; do
    kubectl --context "$ctx" -n flux-system delete "$k" >/dev/null
  done
  kubectl --context "$ctx" -n flux-system delete gitrepository "$old_source" --ignore-not-found >/dev/null
  log "Hub $ctx: fleet/$1/ applied; the old Kustomizations are gone, their objects kept"
}
handover np
handover pr

# ---- 3. Archive the old repositories -------------------------------------------------------------
for repo in fleet-np fleet-pr; do
  exists "$api/repos/${GITEA_ORG}/$repo" && call -X PATCH "$api/repos/${GITEA_ORG}/$repo" -d '{"archived": true}' >/dev/null
done
log "fleet-np and fleet-pr archived; both hubs read fleet (ADR-015)"
