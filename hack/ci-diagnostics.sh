#!/usr/bin/env bash
# What a failed CI job prints: module state, pods that are not running, core's and each
# not-Ready module's logs, clusters, and Flux. hack/ci-diagnostics.sh [context...] (default kind-hub)
contexts=("$@")
[[ ${#contexts[@]} -eq 0 ]] && contexts=(kind-hub)
section() { echo; echo "===== $*"; }
for c in "${contexts[@]}"; do
  k() { kubectl --context "$c" "$@" 2>&1 || true; }
  section "$c: modules"
  k get modules -o wide
  for m in $(kubectl --context "$c" get modules -o jsonpath='{range .items[?(@.status.phase!="Ready")]}{.metadata.name}{" "}{end}' 2>/dev/null); do
    section "$c: module $m (not Ready)"
    k get module "$m" -o jsonpath='{range .status.conditions[*]}{.type}={.status} {.reason}: {.message}{"\n"}{end}'
    k -n "ssp-module-$m" get pods -o wide
    k -n "ssp-module-$m" logs "deploy/ssp-$m" --tail=150 --all-containers
  done
  section "$c: node capacity"
  k describe nodes | grep -A8 'Allocated resources'
  section "$c: pods not running"
  k get pods -A --field-selector=status.phase!=Running,status.phase!=Succeeded -o wide
  section "$c: warning events"
  k get events -A --field-selector=type=Warning --sort-by=.lastTimestamp | tail -40
  section "$c: ssp-core"
  k -n ssp-system logs deploy/ssp-core --tail=300
  section "$c: clusters and applications"
  k get kubernetesclusters,applications,releasebindings -A -o wide
  k get clusters.cluster.x-k8s.io,managedclusters -A
  section "$c: Flux"
  k -n flux-system get kustomizations,gitrepositories
done
