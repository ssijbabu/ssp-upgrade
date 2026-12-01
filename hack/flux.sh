#!/usr/bin/env bash
# Installs Flux on the hub and points it at the Gitea fixture repositories.
source "$(dirname "$0")/lib.sh"
need flux kubectl curl

# helm-controller: the module manager installs each module's chart as a HelmRelease (ADR-012).
if ! hub get deploy -n flux-system helm-controller >/dev/null 2>&1; then
  log "Installing Flux"
  flux install --context "$HUB_CONTEXT" \
    --components=source-controller,kustomize-controller,helm-controller,notification-controller >/dev/null
fi
# Until plan week 5, flux-platform was cluster-admin.
hub delete clusterrolebinding flux-platform-admin --ignore-not-found >/dev/null
hub apply -f "$ROOT/hack/manifests/flux-tenants.yaml" >/dev/null
# Week 12 renamed platform-identity to platform-stack: hand its objects over without pruning them.
if hub -n flux-system get kustomization platform-identity >/dev/null 2>&1; then
  hub -n flux-system patch kustomization platform-identity --type merge -p '{"spec":{"prune":false}}' >/dev/null
  hub -n flux-system delete kustomization platform-identity >/dev/null
fi
# The stack's add-ons moved into modules (identity, supply-chain, dev-environment), which the module
# manager installs with the stack's values: platform-stack has nothing left to apply.
hub -n flux-system delete kustomization platform-stack --ignore-not-found >/dev/null
if [[ $STACK == np ]]; then
  hub apply -f "$ROOT/hack/manifests/flux-sources.yaml" >/dev/null
  # Commit statuses in Gitea (plan week 18).
  source "$ROOT/.local/gitea.env"
  hub -n flux-system create secret generic gitea-commit-status --from-literal=token="$GITEA_ADMIN_TOKEN" \
    --dry-run=client -o yaml | hub apply -f - >/dev/null
  hub apply -f "$ROOT/hack/manifests/flux-notifications.yaml" >/dev/null
  log "Flux applies platform and fleet/np/ (clusters, environments, promotion-paths, applications) from Gitea, each as a scoped service account"
else
  # fleet (pr/) and releases-pr: Flux applies only commits signed with Gitea's key (SR-9, ADR-015).
  # Its public key is public information; Gitea serves it.
  key=$(curl -fsS "http://localhost:${GITEA_HOST_PORT}/api/v1/signing-key.gpg")
  [[ $key == *"BEGIN PGP PUBLIC KEY BLOCK"* ]] || die "Gitea has no signing key (hack/gitea.sh sets one up)"
  hub -n flux-system create secret generic gitea-merge-key --from-literal=gitea.asc="$key" \
    --dry-run=client -o yaml | hub apply -f - >/dev/null
  sed "s|@GITEA@|${GITEA_IN_CLUSTER_URL}|g" "$ROOT/hack/manifests/flux-sources-pr.yaml" | hub apply -f - >/dev/null
  log "Flux applies platform, fleet/pr/ and releases-pr (signed commits only) from Gitea"
fi
