# Shared by the cut-over scripts.
source "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PRINT=false
[[ ${1:-} == --print ]] && { PRINT=true; shift; }

# Marks an existing object as part of a Helm release, so that installing the chart adopts it
# instead of failing on "exists and cannot be imported".
adopt() { # kind name namespace(or -) release releaseNamespace
  local ns=()
  [[ $3 != - ]] && ns=(-n "$3")
  if $PRINT; then
    echo "kubectl ${ns[*]} annotate --overwrite $1 $2 meta.helm.sh/release-name=$4 meta.helm.sh/release-namespace=$5"
    echo "kubectl ${ns[*]} label --overwrite $1 $2 app.kubernetes.io/managed-by=Helm"
    return
  fi
  hub "${ns[@]}" get "$1" "$2" >/dev/null 2>&1 || return 0
  hub "${ns[@]}" annotate --overwrite "$1" "$2" "meta.helm.sh/release-name=$4" "meta.helm.sh/release-namespace=$5" >/dev/null
  hub "${ns[@]}" label --overwrite "$1" "$2" app.kubernetes.io/managed-by=Helm >/dev/null
}

# Bindings that are not Ready, for the checks after each step.
not_ready() {
  hub get releasebindings.ssp.io -A -o json | python3 -c '
import json, sys
for b in json.load(sys.stdin)["items"]:
    c = {x["type"]: x for x in b.get("status", {}).get("conditions", [])}
    if c.get("Ready", {}).get("status") != "True" and b["spec"].get("state", "Active") != "Undeploy":
        print(b["metadata"]["namespace"] + "/" + b["metadata"]["name"], c.get("Ready", {}).get("reason", ""))'
}

# Waits up to $1 seconds for every binding to be Ready again.
wait_bindings() {
  local deadline=$((SECONDS + ${1:-300}))
  while (( SECONDS < deadline )); do
    [[ -z $(not_ready) ]] && { log "every binding is Ready"; return 0; }
    sleep 10
  done
  warn "bindings not Ready after ${1:-300}s:"; not_ready >&2; return 1
}
