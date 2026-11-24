#!/usr/bin/env bash
# Week 1 demo: create a local cluster by hand with Cluster API, then let OCM's ClusterImporter
# import it. Shows the path SSP automates: Cluster API cluster <name>/<name> + ManagedCluster <name>.
#   hack/import-demo.sh [name]    (default: demo)    hack/import-demo.sh --delete [name]
source "$(dirname "$0")/lib.sh"
need kubectl clusterctl

if [[ ${1:-} == --delete ]]; then
  name=${2:-demo}
  hub delete managedcluster "$name" --ignore-not-found
  hub -n "$name" delete clusters.cluster.x-k8s.io "$name" --ignore-not-found --wait
  hub delete namespace "$name" --ignore-not-found
  exit 0
fi
name=${1:-demo}
version=${KIND_NODE_IMAGE##*:}

log "Creating Cluster API cluster $name/$name from ClusterClass ssp-docker ($version)"
hub create namespace "$name" --dry-run=client -o yaml | hub apply -f - >/dev/null
hub -n "$name" apply -f - >/dev/null <<YAML
apiVersion: v1
kind: ConfigMap
metadata: {name: kindnet}
data:
  kindnet.yaml: |
$(sed 's/^/    /' "$ROOT/modules/clusters-local/package/sources/kindnet.yaml")
---
apiVersion: addons.cluster.x-k8s.io/v1beta2
kind: ClusterResourceSet
metadata: {name: cni}
spec:
  clusterSelector: {matchLabels: {cni: kindnet}}
  strategy: ApplyOnce
  resources: [{kind: ConfigMap, name: kindnet}]
---
apiVersion: cluster.x-k8s.io/v1beta2
kind: Cluster
metadata:
  name: $name
  labels: {cni: kindnet}
spec:
  clusterNetwork:
    pods: {cidrBlocks: ["${LOCAL_POD_CIDR}"]}
    services: {cidrBlocks: ["10.128.0.0/12"]}
    serviceDomain: cluster.local
  topology:
    classRef: {name: ssp-docker, namespace: ssp-cluster-classes}
    version: $version
    controlPlane: {replicas: 1}
    workers:
      machineDeployments: [{class: default-worker, name: md-0, replicas: 1}]
    variables:
      - {name: imageRepository, value: ""}
      - {name: etcdImageTag, value: ""}
      - {name: coreDNSImageTag, value: ""}
YAML

log "Waiting for the control plane and worker (several minutes)"
hub -n "$name" wait clusters.cluster.x-k8s.io/"$name" --for=condition=ControlPlaneAvailable --timeout=900s
hub -n "$name" wait clusters.cluster.x-k8s.io/"$name" --for=condition=WorkersAvailable --timeout=900s

log "Letting OCM's registration controller read this cluster's kubeconfig Secret (and nothing else)"
hub -n "$name" apply -f - >/dev/null <<YAML
apiVersion: rbac.authorization.k8s.io/v1
kind: Role
metadata: {name: ocm-import-kubeconfig}
rules:
  - apiGroups: [""]
    resources: [secrets]
    resourceNames: [$name-kubeconfig]
    verbs: [get]
---
apiVersion: rbac.authorization.k8s.io/v1
kind: RoleBinding
metadata: {name: ocm-import-kubeconfig}
roleRef: {apiGroup: rbac.authorization.k8s.io, kind: Role, name: ocm-import-kubeconfig}
subjects:
  - {kind: ServiceAccount, name: registration-controller-sa, namespace: open-cluster-management-hub}
YAML

log "Creating ManagedCluster $name; OCM's ClusterImporter deploys the klusterlet"
hub apply -f - >/dev/null <<YAML
apiVersion: cluster.open-cluster-management.io/v1
kind: ManagedCluster
metadata:
  name: $name
spec:
  hubAcceptsClient: true
YAML
hub wait managedcluster/"$name" --for=condition=ManagedClusterConditionAvailable --timeout=600s
hub get managedcluster "$name"
log "Imported. Delete with: hack/import-demo.sh --delete $name"
