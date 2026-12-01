#!/usr/bin/env bash
# Hub-side scale test (plan week 16, day 76): 50 clusters and 2,000 ManifestWorks.
#
# Real clusters do not fit on one machine, so the clusters are simulated: ManagedClusters with no
# agent, kept Available by renewing their leases from this script (OCM's own scale tests do the
# same). Everything else is real: an application in fleet (np/), COMPONENTS components with a binding
# to the environment "scale" in its own Gitea repository, SSP rendering and OCM fanning out one
# ManifestWork per component and cluster. The works are never applied (no agent); the test measures
# the hub: time to deliver, SSP's memory, and the number of works.
#
#   hack/scale-test.sh [clusters] [components]      (default 50 40, i.e. 2,000 ManifestWorks)
#   hack/scale-test.sh --clean
source "$(dirname "$0")/lib.sh"
need kubectl curl git python3
source "$ROOT/.local/gitea.env"
CLUSTERS=${1:-50}
COMPONENTS=${2:-40}
APP=scale
SET=team-scale
api="${GITEA_URL}/api/v1"
call() { curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" -H 'Content-Type: application/json' "$@"; }
put_file() { # repo path content message
  local sha
  sha=$(call "$api/repos/${GITEA_ORG}/$1/contents/$2" 2>/dev/null | python3 -c 'import json,sys; print(json.load(sys.stdin).get("sha",""))' 2>/dev/null || true)
  local body
  body=$(python3 -c 'import base64,json,sys; d={"branch":"main","message":sys.argv[3],"content":base64.b64encode(sys.argv[2].encode()).decode()}; s=sys.argv[4]; d.update({"sha":s} if s else {}); print(json.dumps(d))' "$2" "$3" "$4" "$sha")
  call -X "$([[ -n $sha ]] && echo PUT || echo POST)" "$api/repos/${GITEA_ORG}/$1/contents/$2" -d "$body" >/dev/null
}
delete_file() {
  local sha
  sha=$(call "$api/repos/${GITEA_ORG}/$1/contents/$2" 2>/dev/null | python3 -c 'import json,sys; print(json.load(sys.stdin).get("sha",""))' 2>/dev/null || true)
  [[ -n $sha ]] && call -X DELETE "$api/repos/${GITEA_ORG}/$1/contents/$2" -d "{\"branch\":\"main\",\"message\":\"scale: clean\",\"sha\":\"$sha\"}" >/dev/null || true
}
names() { for i in $(seq -w 1 "$CLUSTERS"); do echo "scale-$i"; done; }

if [[ ${1:-} == --clean ]]; then
  log "Removing the scale test"
  delete_file fleet "np/applications/$APP.yaml"
  delete_file fleet "np/environments/scale.yaml"
  call -X DELETE "$api/repos/${GITEA_ORG}/$APP" >/dev/null || true
  hub get managedclusters -o name | grep '/scale-' | xargs -r kubectl --context "$HUB_CONTEXT" delete --wait=false >/dev/null
  hub delete managedclusterset "$SET" --ignore-not-found >/dev/null
  exit 0
fi

log "Simulating $CLUSTERS clusters"
hub apply -f - >/dev/null <<EOF
apiVersion: cluster.open-cluster-management.io/v1beta2
kind: ManagedClusterSet
metadata: {name: $SET, labels: {ssp.io/managed: "true"}}
spec: {clusterSelector: {selectorType: ExclusiveClusterSetLabel}}
EOF
for c in $(names); do
  hub apply -f - >/dev/null <<EOF
apiVersion: cluster.open-cluster-management.io/v1
kind: ManagedCluster
metadata:
  name: $c
  labels: {cluster.open-cluster-management.io/clusterset: $SET, ssp.io/environment: scale, ssp.io/managed: "true", ssp.io/team: scale}
spec: {hubAcceptsClient: true, leaseDurationSeconds: 60}
EOF
done
renew() {
  local now
  now=$(date -u +%Y-%m-%dT%H:%M:%S.000000Z)
  for c in $(names); do
    hub -n "$c" patch lease managed-cluster-lease --type merge -p "{\"spec\":{\"renewTime\":\"$now\"}}" >/dev/null 2>&1 || true
    hub patch managedcluster "$c" --subresource status --type merge -p "{\"status\":{\"conditions\":[
      {\"type\":\"ManagedClusterConditionAvailable\",\"status\":\"True\",\"reason\":\"Simulated\",\"message\":\"scale test\",\"lastTransitionTime\":\"$now\"},
      {\"type\":\"ManagedClusterJoined\",\"status\":\"True\",\"reason\":\"Simulated\",\"message\":\"scale test\",\"lastTransitionTime\":\"$now\"}]}}" >/dev/null 2>&1 || true
  done
}
( while true; do renew; sleep 20; done ) &
renewer=$!
trap 'kill $renewer 2>/dev/null' EXIT
renew

log "Application $APP with $COMPONENTS components bound to scale"
put_file fleet np/environments/scale.yaml "apiVersion: ssp.io/v1alpha1
kind: Environment
metadata: {name: scale}
spec: {stack: np, production: false}
" "scale: environment"
call -X POST "$api/orgs/${GITEA_ORG}/repos" -d "{\"name\": \"$APP\", \"private\": false, \"default_branch\": \"main\", \"auto_init\": true}" >/dev/null 2>&1 || true
work=$(mktemp -d)
git clone -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/${APP}.git" "$work"
mkdir -p "$work/deploy/components" "$work/deploy/bindings/scale"
for i in $(seq -w 1 "$COMPONENTS"); do
  cat > "$work/deploy/components/c$i.yaml" <<EOF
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
  container: {image: "nginxinc/nginx-unprivileged:1.29-alpine"}
  endpoints: {http: {type: HTTP, port: 8080, visibility: [project]}}
EOF
  cat > "$work/deploy/bindings/scale/c$i.yaml" <<EOF
apiVersion: ssp.io/v1alpha1
kind: ReleaseBinding
metadata: {name: c$i-scale}
spec: {component: c$i, environment: scale}
EOF
done
git -C "$work" add -A
git -C "$work" -c user.name=scale -c user.email=scale@ssp.local commit -q -m "scale: $COMPONENTS components"
git -C "$work" push -q origin main
rm -rf "$work"
start=$SECONDS
put_file fleet "np/applications/$APP.yaml" "apiVersion: ssp.io/v1alpha1
kind: Application
metadata: {name: $APP}
spec:
  owner: {team: scale, groups: [sg-scale]}
  type: standard
  clusterSets: [$SET]
  repository: {url: ${GITEA_IN_CLUSTER_URL}/${GITEA_ORG}/${APP}.git, branch: main, path: ./deploy}
" "scale: application"

expected=$((CLUSTERS * COMPONENTS))
log "Waiting for $expected ManifestWorks (each component on each cluster)"
while :; do
  works=0
  for c in $(names); do
    n=$(hub -n "$c" get manifestworks -o name 2>/dev/null | grep -c "ssp-app-$APP" || true)
    works=$((works + n))
  done
  printf '\r%5d/%d works after %4d s   ' "$works" "$expected" $((SECONDS - start))
  (( works >= expected )) && break
  (( SECONDS - start > 1800 )) && { echo; die "not all works after 30 minutes"; }
  sleep 10
done
echo
mem=$(hub -n ssp-system top pod -l app.kubernetes.io/name=ssp-controllers --no-headers 2>/dev/null | awk '{print $3}' | tr '\n' ' ')
log "Result: $CLUSTERS clusters, $COMPONENTS components, $expected ManifestWorks in $((SECONDS - start)) s; SSP memory: ${mem:-n/a}"
log "Clean up with: hack/scale-test.sh --clean"
