#!/usr/bin/env bash
# Builds the SSP controllers image, loads it into the hub and deploys it with its CRDs and
# admission webhook.
source "$(dirname "$0")/lib.sh"
need kind kubectl docker
cd "$ROOT"

log "Building the controllers image"
./mvnw -q -pl controllers -am -DskipTests -Dspotless.check.skip=true package -Dquarkus.container-image.build=true
image=ssp/ssp-controllers:dev
if ! kind load docker-image "$image" --name "$HUB_CLUSTER" >/dev/null 2>&1; then
  # kind 0.31 cannot read the containerd config of newer node images; import into containerd directly.
  docker save "$image" | docker exec -i "${HUB_CLUSTER}-control-plane" ctr -n k8s.io images import --digests - >/dev/null
fi

log "Applying CRDs"
crds=(controllers/target/kubernetes/*.ssp.io-v1.yml)
# v1beta1 beside v1alpha1, stored as v1beta1 (plan week 25).
python3 hack/beta-crds.py "${crds[@]}"
args=(); for f in "${crds[@]}"; do args+=(-f "$f"); done
hub apply --server-side --force-conflicts "${args[@]}" >/dev/null
names=(); for f in "${crds[@]}"; do names+=("crd/$(basename "$f" -v1.yml)"); done
hub wait --for condition=Established "${names[@]}" --timeout=60s >/dev/null

log "Deploying the controllers"
hub create namespace ssp-system --dry-run=client -o yaml | hub apply -f - >/dev/null
hub apply -f config/webhook/certificate.yaml >/dev/null
retry 120 hub -n ssp-system get secret ssp-webhook-tls
hub apply -f controllers/target/kubernetes/kubernetes.yml >/dev/null
# The stack's own registry and trust domain (plan week 12); np uses the defaults.
hub -n ssp-system set env deploy/ssp-controllers \
  "SSP_BUILD_PUSH_REGISTRY=${HUB_HOST}:30500" "SSP_IDENTITY_TRUST_DOMAIN=${TRUST_DOMAIN}" \
  "SSP_STACK=${STACK}" >/dev/null
hub -n ssp-system rollout restart deploy/ssp-controllers >/dev/null
hub -n ssp-system rollout status deploy/ssp-controllers --timeout=300s >/dev/null
hub apply -f config/webhook/validating-webhook.yaml >/dev/null
hub apply -f config/rbac/roles.yaml -f config/policy/app-namespace-delivery.yaml -f config/webhook/pod-disruption-budget.yaml >/dev/null
if [[ $STACK == pr ]]; then
  # Production: only Flux writes application kinds; releases must be exported (SR-9, plan week 12).
  hub apply -f config/policy/production-flux-only.yaml >/dev/null
fi
log "SSP is running in ssp-system"
