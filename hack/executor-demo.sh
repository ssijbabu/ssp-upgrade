#!/usr/bin/env bash
# Plan week 4, day 18: proves the limits of a ManifestWork executor on payments-dv.
#   1. A platform-owned ManifestWork (no executor) prepares namespace exec-demo with the
#      ServiceAccount ssp-app-exec-demo and a Role that only covers that namespace.
#   2. A ManifestWork with spec.executor = that ServiceAccount writes a ConfigMap in exec-demo
#      (allowed) and one in default (refused); the work reports the error.
#   3. On the hub, a user who may create ManifestWorks but lacks execute-as for that ServiceAccount
#      cannot create the work.
# Cleans up after itself.
source "$(dirname "$0")/lib.sh"
need kubectl
cluster=${1:-payments-dv}
sa=ssp-app-exec-demo

cleanup() { hub -n "$cluster" delete manifestwork exec-demo-prepare exec-demo-app --ignore-not-found >/dev/null 2>&1 || true
            hub delete clusterrole ssp-exec-demo-writer --ignore-not-found >/dev/null 2>&1 || true
            hub delete clusterrolebinding ssp-exec-demo-writer --ignore-not-found >/dev/null 2>&1 || true; }
trap cleanup EXIT

log "1. Preparing namespace exec-demo on $cluster (platform work, no executor)"
hub apply -f - >/dev/null <<YAML
apiVersion: work.open-cluster-management.io/v1
kind: ManifestWork
metadata: {name: exec-demo-prepare, namespace: $cluster}
spec:
  workload:
    manifests:
      - {apiVersion: v1, kind: Namespace, metadata: {name: exec-demo}}
      - {apiVersion: v1, kind: ServiceAccount, metadata: {name: $sa, namespace: exec-demo}}
      - apiVersion: rbac.authorization.k8s.io/v1
        kind: Role
        metadata: {name: executor, namespace: exec-demo}
        rules: [{apiGroups: [""], resources: [configmaps], verbs: ["*"]}]
      - apiVersion: rbac.authorization.k8s.io/v1
        kind: RoleBinding
        metadata: {name: executor, namespace: exec-demo}
        roleRef: {apiGroup: rbac.authorization.k8s.io, kind: Role, name: executor}
        subjects: [{kind: ServiceAccount, name: $sa, namespace: exec-demo}]
YAML
retry 180 bash -c "kubectl --context $HUB_CONTEXT -n $cluster get manifestwork exec-demo-prepare -o jsonpath='{.status.conditions[?(@.type==\"Available\")].status}' | grep -q True"
log "   prepared"

work() { cat <<YAML
apiVersion: work.open-cluster-management.io/v1
kind: ManifestWork
metadata: {name: exec-demo-app, namespace: $cluster}
spec:
  executor:
    subject:
      type: ServiceAccount
      serviceAccount: {namespace: exec-demo, name: $sa}
  workload:
    manifests:
      - {apiVersion: v1, kind: ConfigMap, metadata: {name: inside, namespace: exec-demo}, data: {ok: "yes"}}
      - {apiVersion: v1, kind: ConfigMap, metadata: {name: outside, namespace: default}, data: {ok: "no"}}
YAML
}

log "3. Hub: a user without execute-as cannot create a work with this executor"
hub apply -f - >/dev/null <<YAML
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata: {name: ssp-exec-demo-writer}
# Explicit verbs: "*" would include execute-as, which allows any executor.
rules: [{apiGroups: [work.open-cluster-management.io], resources: [manifestworks], verbs: [get, list, watch, create, update, patch, delete]}]
---
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRoleBinding
metadata: {name: ssp-exec-demo-writer}
roleRef: {apiGroup: rbac.authorization.k8s.io, kind: ClusterRole, name: ssp-exec-demo-writer}
subjects: [{kind: User, name: exec-demo-user, apiGroup: rbac.authorization.k8s.io}]
YAML
if out=$(work | hub apply --as exec-demo-user -f - 2>&1); then
  die "exec-demo-user created a work with executor $sa: $out"
fi
log "   refused: ${out#*: }"

log "2. Cluster: the executor may write exec-demo, not default"
work | hub apply -f - >/dev/null
retry 180 bash -c "kubectl --context $HUB_CONTEXT -n $cluster get manifestwork exec-demo-app -o jsonpath='{.status.resourceStatus.manifests[*].conditions[?(@.type==\"Applied\")].status}' | grep -q True"
sleep 5
hub -n "$cluster" get manifestwork exec-demo-app -o json | python3 -c '
import json, sys
w = json.load(sys.stdin)
ok = True
for m in w["status"]["resourceStatus"]["manifests"]:
    meta = m["resourceMeta"]
    applied = next((c for c in m["conditions"] if c["type"] == "Applied"), {})
    print("   %-10s %-8s Applied=%s %s" % (meta["namespace"], meta["name"], applied.get("status"), applied.get("message", "")[:150]))
    want = "True" if meta["namespace"] == "exec-demo" else "False"
    ok = ok and applied.get("status") == want
work_applied = next(c for c in w["status"]["conditions"] if c["type"] == "Applied")
print("   work: Applied=%s (%s)" % (work_applied["status"], work_applied.get("reason")))
sys.exit(0 if ok else 1)
' || die "the executor limits did not hold"
log "Executor limits hold: inside its namespace allowed, outside refused and reported"
