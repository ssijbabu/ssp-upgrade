#!/usr/bin/env bash
# The Git hosts' credentials on this hub (ADR-015): the git-gitea provider reads the token of each
# GitHost's spec.auth.secretRef in ssp-system. Locally both Gitea hosts (organisations ssp and labs,
# fixtures/platform/git-hosts) use the ssp-bot user's token. Idempotent; run for each stack.
source "$(dirname "$0")/lib.sh"
need kubectl
[[ -f $ROOT/.local/gitea.env ]] || die "run hack/kind-up.sh on the np hub first (its Gitea holds every repository)"
source "$ROOT/.local/gitea.env"
[[ -n ${GITEA_BOT_TOKEN:-} ]] || die "no ssp-bot token in .local/gitea.env: run hack/gitea-repos.sh"
hub create namespace ssp-system --dry-run=client -o yaml | hub apply -f - >/dev/null
hub -n ssp-system create secret generic gitea-ssp-bot --from-literal=token="$GITEA_BOT_TOKEN" \
  --dry-run=client -o yaml | hub apply -f - >/dev/null
log "Git host credentials in ssp-system/gitea-ssp-bot ($STACK hub)"
