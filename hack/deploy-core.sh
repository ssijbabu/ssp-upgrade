#!/usr/bin/env bash
# Builds SSP core and installs (or upgrades) its chart on the local hub (ADR-010). Modules are not
# installed here: the module manager installs what the platform repository lists.
source "$(dirname "$0")/lib.sh"
need kind kubectl docker helm python3
cd "$ROOT"

log "Building the core image"
./mvnw -q -pl core -am -DskipTests -Dspotless.check.skip=true package -Dquarkus.container-image.build=true
image=ssp/ssp-core:dev
if ! kind load docker-image "$image" --name "$HUB_CLUSTER" >/dev/null 2>&1; then
  docker save "$image" | docker exec -i "${HUB_CLUSTER}-control-plane" ctr -n k8s.io images import --digests - >/dev/null
fi

log "Core CRDs (v1alpha1 and v1beta1 served, v1beta2 through the conversion webhook)"
tools/ssp-module/ssp-module core-chart >/dev/null
# Helm installs a chart's crds/ once and never upgrades them: apply them, so schema changes land.
hub apply --server-side --force-conflicts --field-manager=ssp-deploy-core -f charts/ssp-core/crds/ >/dev/null

log "Installing the core chart"
hub create namespace ssp-system --dry-run=client -o yaml | hub apply -f - >/dev/null
# --skip-crds: applied above (Helm would install them on first install, conflicting with that apply).
helm --kube-context "$HUB_CONTEXT" upgrade --install ssp-core charts/ssp-core -n ssp-system --skip-crds \
  --set stack="$STACK" --set image.tag=dev --wait --timeout 5m >/dev/null
# The tag stays "dev", so Helm sees no change after a rebuild: restart onto the image just loaded.
hub -n ssp-system rollout restart deploy/ssp-core >/dev/null
hub -n ssp-system rollout status deploy/ssp-core --timeout=5m >/dev/null
log "SSP core is running in ssp-system"
