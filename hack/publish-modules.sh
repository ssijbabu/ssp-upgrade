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

# hack/publish-modules.sh [module...]: only these (default: every module). Empty names are skipped.
pkgs=()
for m in "$@"; do
  if [[ -n $m ]]; then pkgs+=("modules/$m/package"); fi
done
if [[ ${#pkgs[@]} -eq 0 ]]; then pkgs=(modules/*/package); fi

# Build every module's image in one parallel Maven run (with the SSP libraries they use), rather
# than one Maven run per module.
projects=()
for pkg in "${pkgs[@]}"; do
  d=$(dirname "$pkg")
  if [[ -f $d/pom.xml ]]; then projects+=("$d"); elif [[ -f $d/controller/pom.xml ]]; then projects+=("$d/controller"); fi
done
if [[ ${#projects[@]} -gt 0 ]]; then
  log "Building ${#projects[@]} module images"
  ./mvnw -q -B -T 1C package -DskipTests -Dspotless.check.skip=true -Dquarkus.container-image.build=true \
    -pl "$(IFS=,; echo "${projects[*]}")" -am
fi

for pkg in "${pkgs[@]}"; do
  name=$(basename "$(dirname "$pkg")")
  log "Module $name"
  tools/ssp-module/ssp-module package "$pkg" >/dev/null
  # Builds tag the image :dev; the module's chart runs ssp/ssp-module-<name>:<module version>.
  image=ssp/ssp-module-$name:dev
  if docker image inspect "$image" >/dev/null 2>&1; then
    version=$(python3 -c 'import sys,yaml; print(yaml.safe_load(open(sys.argv[1]))["spec"]["version"])' "$pkg/module.yaml")
    docker tag "$image" "ssp/ssp-module-$name:$version"
    load_image "ssp/ssp-module-$name:$version"
    # Same tag, new image: restart the module if it already runs.
    hub -n "ssp-module-$name" rollout restart deploy -l app.kubernetes.io/name="ssp-$name" >/dev/null 2>&1 || true
  fi
  digest=$(tools/ssp-module/ssp-module push "$pkg" "$registry/ssp-modules/$name")
  COSIGN_PASSWORD="" tools/ssp-module/ssp-module sign "$registry/ssp-modules/$name@$digest" --key "$key" >/dev/null
done
# Locally the version stays the same and only the digest changes; a Ready module is checked again
# every ten minutes. Restarting core makes the module manager resolve every module now.
if hub -n ssp-system get deploy/ssp-core >/dev/null 2>&1; then
  hub -n ssp-system rollout restart deploy/ssp-core >/dev/null
  hub -n ssp-system rollout status deploy/ssp-core --timeout=5m >/dev/null
fi
