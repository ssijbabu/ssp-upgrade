#!/usr/bin/env bash
# Enables only the given modules on the local hub, by changing modules/kustomization.yaml in the
# platform repository (as ssp-admin), the way a platform engineer would in a pull request.
#   hack/select-modules.sh core                 core only (the core-only stack, plan week 3)
#   hack/select-modules.sh build,observability  these modules (and core)
source "$(dirname "$0")/lib.sh"
need git
set -a; source "$ROOT/.local/gitea.env"; set +a
work=$(mktemp -d)
git clone -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/ssp/platform.git" "$work"
{
  echo "apiVersion: kustomize.config.k8s.io/v1beta1"
  echo "kind: Kustomization"
  echo "resources:"
  echo "  - trust.yaml"
  IFS=, read -ra wanted <<<"$1"
  for m in "${wanted[@]}"; do
    [[ $m == core ]] && continue
    [[ -f $work/modules/$m.yaml ]] || die "no module $m in the platform repository"
    echo "  - $m.yaml"
  done
} >"$work/modules/kustomization.yaml"
git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -qam "Enable modules: $1" || true
git -C "$work" push -q origin main
rm -rf "$work"
log "Modules enabled: $1"
