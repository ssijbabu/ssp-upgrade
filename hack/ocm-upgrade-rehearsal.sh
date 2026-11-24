#!/usr/bin/env bash
# OCM upgrade rehearsal in kind (plan week 19, days 91 and 95): upgrades the hub's OCM and every
# klusterlet to a new clusteradm/OCM version while SSP runs, then checks that SSP re-rendered
# nothing (no ManifestWorkReplicaSet changed generation) and every cluster is Available again.
#   hack/ocm-upgrade-rehearsal.sh v1.5.0
source "$(dirname "$0")/lib.sh"
need kubectl clusteradm
to=${1:?usage: hack/ocm-upgrade-rehearsal.sh <OCM version, for example v1.5.0>}
snapshot() {
  hub get manifestworkreplicasets -A -o jsonpath='{range .items[*]}{.metadata.namespace}/{.metadata.name} {.metadata.generation}{"\n"}{end}' | sort
}
before=$(mktemp); after=$(mktemp); trap 'rm -f "$before" "$after"' EXIT
snapshot > "$before"
log "Upgrading the OCM hub to $to"
clusteradm upgrade clustermanager --bundle-version="${to#v}" --context "$HUB_CONTEXT" --wait
for c in $(hub get managedclusters -o jsonpath='{.items[*].metadata.name}'); do
  log "Upgrading the klusterlet on $c"
  kc=$(mktemp)
  hub -n "$c" get secret "$c-kubeconfig" -o jsonpath='{.data.value}' | base64 -d > "$kc"
  clusteradm upgrade klusterlet --bundle-version="${to#v}" --kubeconfig "$kc" --wait || warn "klusterlet upgrade on $c failed"
  rm -f "$kc"
done
log "Waiting for every cluster to be Available"
hub wait managedcluster --all --for=condition=ManagedClusterConditionAvailable --timeout=15m >/dev/null
sleep 120
snapshot > "$after"
diff -u "$before" "$after" && log "OCM $to: no delivery changed" || die "deliveries changed during the OCM upgrade"
