#!/usr/bin/env bash
# Pushes the current fixtures/<repo> content to the local Gitea as a new commit on main, so a
# running hub picks up fixture changes without being rebuilt.
#   hack/sync-fixtures.sh [platform|fleet-np ...]   (default: platform)
source "$(dirname "$0")/lib.sh"
need git
[[ -f $ROOT/.local/gitea.env ]] || die "run hack/kind-up.sh first"
source "$ROOT/.local/gitea.env"

repos=("$@"); [[ ${#repos[@]} -eq 0 ]] && repos=(platform)
for repo in "${repos[@]}"; do
  work=$(mktemp -d)
  url="http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/${repo}.git"
  git clone -q "$url" "$work"
  # Replace the tracked content with the fixture, keeping files the fixture does not manage
  # (for example cluster requests added in Gitea).
  if [[ $repo == fleet-np ]]; then
    rsync -a "$ROOT/fixtures/$repo/" "$work/"
  else
    rsync -a --delete --exclude .git "$ROOT/fixtures/$repo/" "$work/"
  fi
  git -C "$work" add -A
  if git -C "$work" diff --cached --quiet; then
    log "$repo: no changes"
  else
    git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "Sync $repo fixture"
    git -C "$work" push -q origin main
    log "$repo: pushed"
  fi
  rm -rf "$work"
done
kubectl --context "$HUB_CONTEXT" -n flux-system annotate gitrepository --all \
  reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
