#!/usr/bin/env bash
# Creates the local hub: prerequisites, SSP core, and the modules the platform repository lists
# (ADR-010, ADR-012):
#   kind cluster "hub" -> OCM hub (ClusterImporter, ManifestWorkReplicaSet) -> Cluster API with the
#   Docker provider (and cert-manager; the clusters-local module needs it) -> Gitea with the fixture
#   repositories -> local registry -> Flux -> core chart -> module artifacts published and signed ->
#   Flux applies modules/*.yaml from the platform repository -> the module manager installs them.
# Rerunning it is safe; finished steps are skipped or reapplied.
#   --no-ssp            stop before core (for working on SSP with quarkus:dev)
#   --modules a,b,c     enable only these modules (core-only: --modules core)
#   --without a,b       every module the platform fixture lists except these (CI: --without portal,
#                       whose image hack/portal-image.sh builds separately)
#   --dev-clusters      also request the development clusters (hack/dev-clusters.sh) and create the
#                       checkout application's repository (hack/app-repo.sh checkout) as soon as
#                       Flux runs, so clusters provision and components build while modules do
# SSP_STACK=pr hack/kind-up.sh creates the production hub pr-hub instead (plan week 12); the np hub
# must exist, because its Gitea holds every repository.
source "$(dirname "$0")/lib.sh"
"$ROOT/hack/tools.sh"
need kind kubectl clusteradm clusterctl flux docker git

# Every cluster is a kind node with its own kubelet; the default inotify limits (128 instances)
# stop the development clusters' control planes from starting.
if [[ -r /proc/sys/fs/inotify/max_user_instances ]] && (( $(cat /proc/sys/fs/inotify/max_user_instances) < 1024 )); then
  warn "fs.inotify.max_user_instances is $(cat /proc/sys/fs/inotify/max_user_instances); development clusters need more:" \
    "sudo sysctl -w fs.inotify.max_user_instances=8192 fs.inotify.max_user_watches=1048576"
fi

deploy_ssp=true
modules=""
dev_clusters=false
while [[ $# -gt 0 ]]; do
  case $1 in
    --no-ssp) deploy_ssp=false ;;
    --dev-clusters) dev_clusters=true ;;
    --modules) modules=$2; shift ;;
    --without)
      modules=$(sed -n 's/^  - \(.*\)\.yaml$/\1/p' "$ROOT/fixtures/platform/modules/kustomization.yaml" |
        grep -vx -e trust $(tr , '\n' <<<"$2" | sed 's/^/-e /') | paste -sd, -)
      shift ;;
    *) die "unknown option $1" ;;
  esac
  shift
done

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
# The token the Git provider module uses on this hub (ADR-015).
"$ROOT/hack/git-hosts.sh"
# Identity roots (Secrets in ssp-identity, public halves in flux-system/ssp-trust-roots): the
# identity module and the add-ons of identity and supply-chain use them.
"$ROOT/hack/identity.sh"
log "Local image registry (builds push here; clusters pull it as localhost:5000)"
hub apply -f "$ROOT/hack/manifests/registry.yaml" >/dev/null
"$ROOT/hack/flux.sh"
# Select the modules first: Flux has already applied every module the fixture lists, and a module
# left out (CI: the portal, whose image is not built) must not be installed, nor waited for.
if [[ -n $modules ]] && $deploy_ssp; then "$ROOT/hack/select-modules.sh" "$modules"; fi
# The clusters wait for the clusters module (Flux retries), and provisioning overlaps the builds.
if $dev_clusters && [[ $STACK == np ]]; then
  "$ROOT/hack/dev-clusters.sh"
  "$ROOT/hack/app-repo.sh" checkout
fi
if $deploy_ssp; then
  "$ROOT/hack/deploy-core.sh"
  # Only the enabled modules (default: every module; --modules core: none).
  publish=()
  for m in ${modules//,/ }; do
    if [[ $m != core ]]; then publish+=("$m"); fi
  done
  if [[ -z $modules || ${#publish[@]} -gt 0 ]]; then
    "$ROOT/hack/publish-modules.sh" "${publish[@]}"
  fi
  # Flux applies the platform repository (core's kinds and modules/*.yaml) on its own schedule;
  # wait for it and for every enabled module, so the end-to-end tests can start right away.
  log "Waiting for Flux to apply the platform repository"
  # Fetch now: otherwise the wait below can pass on the previous revision, before the module
  # selection just pushed is applied, and the module wait finds only the modules already there.
  flux --context "$HUB_CONTEXT" reconcile kustomization platform -n flux-system --with-source --timeout=10m >/dev/null
  # The production hub's Flux sources (platform, fleet/pr/, releases-pr): a hub bootstrap step.
  [[ $STACK == pr ]] && "$ROOT/hack/pr-stack.sh"
  log "Waiting for the modules"
  # Poll the modules there are now (kubectl wait --all keeps waiting for one removed meanwhile).
  deadline=$((SECONDS + 900))
  clusters_applied=false
  while pending=$(hub get modules --no-headers -o custom-columns=N:.metadata.name,P:.status.phase |
    awk '$2 != "Ready" {print $1}' | paste -sd, -); [[ -n $pending ]]; do
    # The development clusters were requested before the clusters module defined KubernetesCluster:
    # have Flux apply them as soon as it is Ready, so they provision while other modules install.
    if $dev_clusters && ! $clusters_applied && [[ $STACK == np ]] && ! grep -qw clusters <<<"${pending//,/ }"; then
      hub -n flux-system annotate kustomization fleet-clusters reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
      clusters_applied=true
    fi
    if (( SECONDS > deadline )); then
      warn "not every module is Ready ($pending):"
      hub get modules >&2 || true
      break
    fi
    sleep 10
  done
  if $dev_clusters && [[ $STACK == np ]]; then
    # Again, in case the early request above came before the module's kinds were served.
    log "Applying the development cluster requests"
    flux --context "$HUB_CONTEXT" reconcile kustomization fleet-clusters -n flux-system --with-source --timeout=5m >/dev/null ||
      warn "fleet-clusters did not apply: kubectl -n flux-system get kustomization fleet-clusters"
  fi
fi

log "Local $STACK hub ready (context $HUB_CONTEXT). Gitea: http://localhost:${GITEA_HOST_PORT} (credentials in .local/gitea.env)"
