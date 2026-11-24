#!/usr/bin/env bash
# Restores a stack's hub from hack/backup.sh (plan week 16, day 78; disaster recovery drill in
# week 25). On a new, empty machine:
#   1. hack/restore.sh <backup> --identity   puts the identity roots back (before kind-up makes new ones)
#   2. hack/kind-up.sh                        builds the hub; identity.sh keeps the restored roots
#   3. hack/restore.sh <backup> --git         pushes every repository back to Gitea
# Flux then re-applies everything: clusters are adopted (Cluster API finds them by name),
# applications and releases come back from Git, and SSP re-renders the same deliveries. Clusters
# keep their SPIRE identities because the roots are the same.
source "$(dirname "$0")/lib.sh"
need kubectl git curl
dir=${1:?usage: hack/restore.sh <backup> --identity|--git}
case ${2:-} in
  --identity)
    if ! kind get clusters | grep -qx "$HUB_CLUSTER"; then
      kind create cluster --name "$HUB_CLUSTER" --image "$KIND_NODE_IMAGE" \
        --config "$ROOT/hack/kind-hub.yaml" --wait 120s
    fi
    hub create namespace ssp-identity --dry-run=client -o yaml | hub apply -f - >/dev/null
    for f in "$dir"/identity/*.yaml; do hub apply -f "$f" >/dev/null; done
    log "Identity roots restored; now run hack/kind-up.sh"
    ;;
  --git)
    source "$ROOT/.local/gitea.env"
    for b in "$dir"/git/*.bundle; do
      r=$(basename "$b" .bundle)
      curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" -H 'Content-Type: application/json' -X POST \
        "${GITEA_URL}/api/v1/orgs/${GITEA_ORG}/repos" -d "{\"name\": \"$r\", \"private\": false}" >/dev/null 2>&1 || true
      tmp=$(mktemp -d)
      git clone -q "$b" "$tmp/$r"
      git -C "$tmp/$r" push -q --force --all "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/$r.git"
      rm -rf "$tmp"
      log "restored $r"
    done
    log "Repositories restored; Flux re-applies them within a minute"
    ;;
  *) die "usage: hack/restore.sh <backup> --identity|--git" ;;
esac
