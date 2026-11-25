#!/usr/bin/env bash
# Plan week 14 (day 69): upgrading SSP must re-render bindings without changing what is delivered.
# Records every application ManifestWorkReplicaSet's generation, deploys the current checkout
# (hack/deploy-core.sh and hack/publish-modules.sh, i.e. vN -> vN+1), waits, and reports the ones that changed. Expect none,
# unless the new version changes rendering on purpose (then the release notes say so).
source "$(dirname "$0")/lib.sh"
need kubectl
snapshot() {
  hub get manifestworkreplicasets -A -o jsonpath='{range .items[*]}{.metadata.namespace}/{.metadata.name} {.metadata.generation}{"\n"}{end}' \
    | grep '^app-' | sort
}
before=$(mktemp); after=$(mktemp); trap 'rm -f "$before" "$after"' EXIT
snapshot > "$before"
log "$(wc -l < "$before") deliveries recorded; deploying core and the modules"
"$ROOT/hack/deploy-core.sh"
"$ROOT/hack/publish-modules.sh"
log "Waiting three minutes for every binding to be reconciled"
sleep 180
snapshot > "$after"
if diff -u "$before" "$after"; then
  log "Upgrade changed no delivery"
else
  die "deliveries changed (above): check the release notes for an intended rendering change"
fi
