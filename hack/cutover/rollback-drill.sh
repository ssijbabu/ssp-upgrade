#!/usr/bin/env bash
# The rollback drill (upgrade plan week 18), on a rehearsal copy of np: one module back to its
# previous version, then the whole layout back to the earlier controllers. Times every step.
source "$(dirname "$0")/lib.sh"
module=${1:-observability}
previous=${2:?usage: rollback-drill.sh <module> <previous version>}
t0=$SECONDS
hub patch "modules.ssp.io/$module" --type merge -p "{\"spec\":{\"source\":{\"version\":\"$previous\"}}}" >/dev/null
hub wait "modules.ssp.io/$module" --for=jsonpath='{.status.observedVersion}'="$previous" --timeout=10m >/dev/null || die "rollback of $module refused: kubectl get module $module -o yaml"
log "module $module back to $previous in $((SECONDS - t0))s"
wait_bindings 300
t1=$SECONDS
while read -r m; do
  [[ -n $m ]] && "$(dirname "$0")/undo-module.sh" "$m"
done < <(tac "$(dirname "$0")/order.txt")
"$(dirname "$0")/undo-storage.sh"
"$(dirname "$0")/undo-core.sh"
wait_bindings 600
log "whole layout back to the earlier controllers in $((SECONDS - t1))s; record both timings in the runbook"
