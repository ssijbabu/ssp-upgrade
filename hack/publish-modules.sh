#!/usr/bin/env bash
# Builds, packages, publishes and signs every first-party module into the local registry, where the
# platform repository's Module objects point (fixtures/platform/modules). The signing key is
# local: .local/module-signing.key (created here), its public half in Secret ssp-module-signing.
source "$(dirname "$0")/lib.sh"
need kind kubectl docker helm oras cosign python3
cd "$ROOT"

# The registry runs on the hub (NodePort 30500); the module manager pulls it in-cluster as
# registry.ssp-registry.svc:5000.
node_ip=$(docker inspect -f "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}" "$HUB_HOST")
registry=${node_ip}:30500
key=.local/module-signing.key
if [[ ! -f $key ]]; then
  log "Creating the local module signing key"
  mkdir -p .local
  COSIGN_PASSWORD="" cosign generate-key-pair --output-key-prefix .local/module-signing >/dev/null
fi
hub -n ssp-system create secret generic ssp-module-signing --from-file=cosign.pub=.local/module-signing.pub \
  --dry-run=client -o yaml | hub apply -f - >/dev/null

for pkg in modules/*/package; do
  name=$(basename "$(dirname "$pkg")")
  log "Module $name"
  tools/ssp-module/ssp-module package "$pkg" --build >/dev/null
  image=ssp/ssp-module-$name:dev
  if docker image inspect "$image" >/dev/null 2>&1; then
    kind load docker-image "$image" --name "$HUB_CLUSTER" >/dev/null 2>&1 || true
  fi
  digest=$(tools/ssp-module/ssp-module push "$pkg" "$registry/ssp-modules/$name")
  COSIGN_PASSWORD="" tools/ssp-module/ssp-module sign "$registry/ssp-modules/$name@$digest" --key "$key" >/dev/null
done
