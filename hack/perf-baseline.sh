#!/usr/bin/env bash
# Plan week 8, day 39: performance baseline. Commits N components (default 50), each with a dv and
# a te binding, to the repository of application "perf" (sets team-payments and shared-te, so
# dv -> payments-dv, te -> payments-te and shared-te: 3 x N deployments), in one push, and measures:
#   - merge to available: from the push until every binding is Ready;
#   - SSP controller and hub node CPU and memory while it works (crictl stats in the hub node);
#   - reconcile load: rendered bundles and replica set writes in SSP's log.
#   hack/perf-baseline.sh [N]          run (prints a Markdown table row set)
#   hack/perf-baseline.sh --delete     remove the application, its repository and everything
source "$(dirname "$0")/lib.sh"
need kubectl git docker
source "$ROOT/.local/gitea.env"
app=perf; n=${1:-50}
api="$GITEA_URL/api/v1"
call() { curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" -H 'Content-Type: application/json' "$@"; }
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT

fleet() { # commit (or delete with "-") applications/perf.yaml in fleet-np
  git clone -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/fleet-np.git" "$work/fleet"
  if [[ $1 == - ]]; then rm -f "$work/fleet/applications/$app.yaml"; else cat > "$work/fleet/applications/$app.yaml" <<YAML
apiVersion: ssp.io/v1alpha1
kind: Application
metadata: {name: $app}
spec:
  owner: {team: payments}
  clusterSets: [team-payments, shared-te]
  repository: {url: "http://gitea-http.gitea.svc.cluster.local:3000/${GITEA_ORG}/$app.git"}
YAML
  fi
  git -C "$work/fleet" add -A
  git -C "$work/fleet" diff --cached --quiet || { git -C "$work/fleet" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "perf: $1 $app"; git -C "$work/fleet" push -q origin main; }
  hub -n flux-system annotate gitrepository fleet-np reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
}

if [[ ${1:-} == --delete ]]; then
  repo="http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/$app.git"
  if git clone -q "$repo" "$work/app" 2>/dev/null; then
    rm -rf "$work/app/deploy/bindings"
    git -C "$work/app" add -A
    git -C "$work/app" diff --cached --quiet || { git -C "$work/app" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "perf: remove bindings"; git -C "$work/app" push -q origin main; }
  fi
  hub -n "app-$app" delete releasebindings --all --wait=false >/dev/null 2>&1 || true
  retry 300 bash -c "[[ -z \$(kubectl --context $HUB_CONTEXT -n app-$app get releasebindings -o name 2>/dev/null) ]]"
  fleet -
  retry 600 bash -c "! kubectl --context $HUB_CONTEXT get ns app-$app"
  call -X DELETE "$api/repos/${GITEA_ORG}/$app" >/dev/null || true
  log "perf removed"
  exit 0
fi

call "$api/repos/${GITEA_ORG}/$app" >/dev/null 2>&1 || call -X POST "$api/orgs/${GITEA_ORG}/repos" -d "{\"name\":\"$app\",\"private\":false,\"default_branch\":\"main\",\"auto_init\":true}" >/dev/null
fleet +
retry 300 bash -c "kubectl --context $HUB_CONTEXT get application $app -o jsonpath='{.status.conditions[?(@.type==\"Ready\")].status}' | grep -q True"
log "Application $app onboarded"

git clone -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/$app.git" "$work/app"
mkdir -p "$work/app/deploy/components" "$work/app/deploy/bindings/dv" "$work/app/deploy/bindings/te"
for i in $(seq -w 1 "$n"); do
  cat > "$work/app/deploy/components/c$i.yaml" <<YAML
apiVersion: ssp.io/v1alpha1
kind: Component
metadata: {name: c$i}
spec: {type: web-service, parameters: {port: 8080}}
---
apiVersion: ssp.io/v1alpha1
kind: Workload
metadata: {name: c$i}
spec:
  component: c$i
  container: {image: nginxinc/nginx-unprivileged:1.29-alpine}
  endpoints: {http: {type: HTTP, port: 8080, visibility: [project]}}
YAML
  for env in dv te; do
    cat > "$work/app/deploy/bindings/$env/c$i.yaml" <<YAML
apiVersion: ssp.io/v1alpha1
kind: ReleaseBinding
metadata: {name: c$i-$env}
spec:
  component: c$i
  environment: $env
  overrides: {parameters: {resources: {cpu: 10m, memory: 32Mi}}}
YAML
  done
done
git -C "$work/app" add -A
git -C "$work/app" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "perf: $n components"

stats() { docker exec "${HUB_CLUSTER}-control-plane" crictl stats -o json 2>/dev/null | python3 -c '
import json,sys
d=json.load(sys.stdin)["stats"]
for s in d:
    if s["attributes"]["labels"].get("io.kubernetes.container.name")=="ssp-controllers":
        print(int(s["memory"]["workingSetBytes"]["value"])//(1<<20), int(s["cpu"]["usageCoreNanoSeconds"]["value"]))'; }
node() { docker stats --no-stream --format '{{.CPUPerc}} {{.MemUsage}}' "${HUB_CLUSTER}-control-plane"; }
read -r mem0 cpu0 < <(stats)
since=$(date -u +%FT%TZ)
start=$(date +%s.%N)
git -C "$work/app" push -q origin main
hub -n "app-$app" annotate gitrepository application reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
total=$((2 * n)); peak_mem=$mem0; peak_node=""; first=""
while :; do
  ready=$(kubectl --context "$HUB_CONTEXT" -n "app-$app" get releasebindings -o jsonpath='{range .items[*]}{.status.conditions[?(@.type=="Ready")].status}{"\n"}{end}' 2>/dev/null | grep -c True || true)
  read -r mem cpu < <(stats); (( mem > peak_mem )) && peak_mem=$mem
  nd=$(node); peak_node="$nd"
  [[ -z $first && $ready -gt 0 ]] && first=$(python3 -c "print(round($(date +%s.%N)-$start,1))")
  printf '\r  %3d/%d bindings ready  (SSP %s MiB)' "$ready" "$total" "$mem" >&2
  (( ready >= total )) && break
  (( $(date +%s) - ${start%.*} > 1800 )) && die "not all ready after 30 minutes"
  sleep 3
done
echo >&2
elapsed=$(python3 -c "print(round($(date +%s.%N)-$start,1))")
read -r mem1 cpu1 < <(stats)
cpu_s=$(python3 -c "print(round(($cpu1-$cpu0)/1e9,1))")
logs=$(hub -n ssp-system logs deploy/ssp-controllers --since-time="$since" 2>/dev/null)
deliveries=$(grep -c "delivering" <<<"$logs" || true)
releases=$(grep -c "new release" <<<"$logs" || true)
deployments=$((3 * n))
cat <<OUT
| Components | Bindings | Clusters | Deployments | First binding Ready | All Ready (merge to available) | SSP CPU used | SSP memory (before → peak) | Hub node at the end | Releases | Replica set writes |
|---|---|---|---|---|---|---|---|---|---|---|
| $n | $total | 3 | $deployments | ${first} s | ${elapsed} s | ${cpu_s} CPU-s | ${mem0} → ${peak_mem} MiB | $peak_node | $releases | $deliveries |
OUT
