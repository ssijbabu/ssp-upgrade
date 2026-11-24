#!/usr/bin/env bash
# Backup of a stack's hub state (plan week 16, day 78). The hub keeps almost nothing of its own:
# everything is rebuilt from Git, except the identity roots. A backup is therefore
#   git/<repo>.bundle      every repository in the Gitea organisation (all branches)
#   identity/*.yaml        the ssp-identity Secrets: SPIRE root, add-on CA, Fulcio CA, TSA key
#   snapshot/*.yaml        SSP's objects as they were (core, module framework and module kinds;
#                          for comparison after a restore, not applied)
#   modules/*.yaml         each module's Flux HelmRelease and OCIRepository (what version ran)
# The identity Secrets are keys: keep the backup encrypted and access-controlled (production:
# they are in Key Vault, and this part is not needed).
#   hack/backup.sh <directory>        (SSP_STACK=pr for the production hub)
source "$(dirname "$0")/lib.sh"
need kubectl git curl python3
dir=${1:?usage: hack/backup.sh <directory>}
mkdir -p "$dir/git" "$dir/identity" "$dir/snapshot"
chmod 700 "$dir"
source "$ROOT/.local/gitea.env"
if [[ $STACK == np ]]; then
  repos=$(curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" "${GITEA_URL}/api/v1/orgs/${GITEA_ORG}/repos?limit=100" \
    | python3 -c 'import json,sys; print(" ".join(r["name"] for r in json.load(sys.stdin)))')
  for r in $repos; do
    tmp=$(mktemp -d)
    git clone -q --mirror "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/$r.git" "$tmp/$r.git"
    git -C "$tmp/$r.git" bundle create -q "$dir/git/$r.bundle" --all
    rm -rf "$tmp"
  done
  log "$(ls "$dir/git" | wc -l) repositories"
fi
for s in spire-upstream-ca spire-agent-ca fulcio-ca tsa-signer; do
  hub -n ssp-identity get secret "$s" -o yaml 2>/dev/null \
    | python3 -c 'import sys,yaml; d=yaml.safe_load(sys.stdin); m=d["metadata"]; d["metadata"]={"name":m["name"],"namespace":m["namespace"]}; print(yaml.safe_dump(d))' \
    > "$dir/identity/$s.yaml" || rm -f "$dir/identity/$s.yaml"
done
chmod 600 "$dir"/identity/*.yaml 2>/dev/null || true
for kind in applications environments promotionpaths componentreleases releasebindings components workloads \
    modules moduledefinitions moduletrusts extensionschemas renderhooks noticesources; do
  hub get "$kind.ssp.io" -A -o yaml > "$dir/snapshot/$kind.yaml" 2>/dev/null || true
done
# Module kinds (ADR-010) and what the module manager installed per module.
for kind in kubernetesclusters.clusters.ssp.io clustertypes.clusters.ssp.io buildruns.build.ssp.io \
    resources.resources.ssp.io alertingpolicies.alerts.ssp.io environmentgateways.networking.ssp.io \
    rebuildpolicies.supplychain.ssp.io productionlinks.production.ssp.io; do
  hub get "$kind" -A -o yaml > "$dir/snapshot/$kind.yaml" 2>/dev/null || true
done
mkdir -p "$dir/modules"
for ns in $(hub get ns -l ssp.io/managed=true -o name | sed 's|namespace/||' | grep '^ssp-module-' || true); do
  hub -n "$ns" get helmreleases.helm.toolkit.fluxcd.io,ocirepositories.source.toolkit.fluxcd.io -o yaml > "$dir/modules/$ns.yaml" 2>/dev/null || true
done
log "Backup of the $STACK hub in $dir (identity keys included: keep it safe)"
