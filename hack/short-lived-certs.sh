#!/usr/bin/env bash
# Renews the OCM agent's client certificate on every cluster whose certificate lives longer than two
# hours (plan week 11, SR-5). The ssp-baseline add-on sets one-hour certificates on the Klusterlet,
# but OCM only replaces a certificate when 20-25% of its life is left: a cluster imported with a
# one-year certificate would keep it for nine months. Removing the agent-name key from the agent's
# Secret makes the agent renew at once, through its current (valid) certificate; no bootstrap
# credential is used. OCM's importer cannot set the expiry itself (render-auto has no option for it).
source "$(dirname "$0")/lib.sh"
need kubectl clusterctl openssl
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
for c in $(hub get managedclusters -o jsonpath='{.items[*].metadata.name}'); do
  clusterctl get kubeconfig "$c" -n "$c" --kubeconfig-context "$HUB_CONTEXT" > "$work/$c"
  k() { kubectl --kubeconfig "$work/$c" -n open-cluster-management-agent "$@"; }
  end=$(k get secret hub-kubeconfig-secret -o jsonpath='{.data.tls\.crt}' | base64 -d | openssl x509 -noout -enddate | cut -d= -f2)
  left=$(( $(date -d "$end" +%s) - $(date +%s) ))
  if (( left <= 7200 )); then
    log "$c: certificate expires in $((left / 60)) minutes"
    continue
  fi
  log "$c: certificate expires in $((left / 86400)) days; renewing"
  k patch secret hub-kubeconfig-secret --type json -p '[{"op":"remove","path":"/data/agent-name"}]' >/dev/null
done
