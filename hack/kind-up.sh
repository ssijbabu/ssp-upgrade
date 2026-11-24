#!/usr/bin/env bash
# Creates the local hub and everything SSP needs on it:
#   kind cluster "hub" -> OCM hub (ClusterImporter, ManifestWorkReplicaSet) -> Cluster API with the
#   Docker provider (and cert-manager) -> Gitea with the fixture repositories -> Flux -> SSP.
# Rerunning it is safe; finished steps are skipped or reapplied.
#   --no-ssp   stop before building and deploying SSP (for working on SSP with quarkus:dev)
# SSP_STACK=pr hack/kind-up.sh creates the production hub pr-hub instead (plan week 12); the np hub
# must exist, because its Gitea holds every repository.
source "$(dirname "$0")/lib.sh"
"$ROOT/hack/tools.sh"
need kind kubectl clusteradm clusterctl flux docker git

deploy_ssp=true
[[ ${1:-} == --no-ssp ]] && deploy_ssp=false

if ! kind get clusters | grep -qx "$HUB_CLUSTER"; then
  log "Creating kind cluster $HUB_CLUSTER ($KIND_NODE_IMAGE)"
  config="$ROOT/hack/kind-hub.yaml"; [[ $STACK == pr ]] && config="$ROOT/hack/kind-pr-hub.yaml"
  kind create cluster --name "$HUB_CLUSTER" --image "$KIND_NODE_IMAGE" --config "$config" --wait 120s
fi
kubectl config use-context "$HUB_CONTEXT" >/dev/null

if ! hub get clustermanager cluster-manager >/dev/null 2>&1; then
  log "Installing the OCM hub (clusteradm ${CLUSTERADM_VERSION})"
  # Output includes a join token; SSP does not use it (clusters are imported), so keep it off the terminal.
  clusteradm init --wait --context "$HUB_CONTEXT" >/dev/null
fi
# render-auto: the importer builds the klusterlet bootstrap config itself from a short-lived
# service account token, so no per-cluster cluster-import-config Secret is stored (SR-5).
log "Enabling OCM features: ClusterImporter (render-auto), ManifestWorkReplicaSet"
hub patch clustermanager cluster-manager --type merge -p '{
  "spec": {
    "registrationConfiguration": {
      "featureGates": [
        {"feature": "ClusterImporter", "mode": "Enable"},
        {"feature": "ManagedClusterAutoApproval", "mode": "Enable"}
      ],
      "autoApproveUsers": ["system:serviceaccount:open-cluster-management:agent-registration-bootstrap"],
      "importerConfiguration": {"renderers": ["render-auto"]}
    },
    "workConfiguration": {
      "featureGates": [{"feature": "ManifestWorkReplicaSet", "mode": "Enable"}]
    }
  }
}' >/dev/null
retry 300 hub -n open-cluster-management-hub rollout status deploy/cluster-manager-registration-controller --timeout=10s

if ! hub get deploy -n capi-system capi-controller-manager >/dev/null 2>&1; then
  log "Installing Cluster API ${CAPI_VERSION} with the Docker provider"
  CLUSTER_TOPOLOGY=true EXP_CLUSTER_RESOURCE_SET=true clusterctl init --kubeconfig-context "$HUB_CONTEXT" \
    --core "cluster-api:${CAPI_VERSION}" \
    --bootstrap "kubeadm:${CAPI_VERSION}" \
    --control-plane "kubeadm:${CAPI_VERSION}" \
    --infrastructure "docker:${CAPI_VERSION}" \
    --wait-providers
fi

if [[ $STACK == np ]]; then
  "$ROOT/hack/gitea.sh"
else
  [[ -f $ROOT/.local/gitea.env ]] || die "create the np hub first (its Gitea holds the repositories)"
fi
log "Local image registry (builds push here; clusters pull it as localhost:5000)"
hub apply -f "$ROOT/hack/manifests/registry.yaml" >/dev/null
"$ROOT/hack/identity.sh"
"$ROOT/hack/observe.sh"
"$ROOT/hack/flux.sh"
if $deploy_ssp; then
  "$ROOT/hack/deploy-ssp.sh"
  # Flux applies the platform (ClusterTypes, ClusterClasses, add-ons) on its own schedule; wait for
  # it so that the end-to-end tests can start as soon as this script returns.
  log "Waiting for Flux to apply the platform repository"
  hub wait -n flux-system kustomization/platform --for=condition=Ready --timeout=10m >/dev/null
  [[ $STACK == pr ]] && "$ROOT/hack/pr-stack.sh"
fi

log "Local $STACK hub ready (context $HUB_CONTEXT). Gitea: http://localhost:${GITEA_HOST_PORT} (credentials in .local/gitea.env)"
