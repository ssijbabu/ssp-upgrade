#!/usr/bin/env bash
# Builds the portal module's image (ssp/ssp-module-portal:<version>) from portal/app, which holds the
# SSP plugins as workspace packages (plugins/ssp, plugins/ssp-backend). Its dependencies are
# installed on first use. The bundles are built in place (dist/ is ignored by Git); the image is
# built from .local/portal-build, which holds only what the Dockerfile copies, plus portal/templates
# as examples/ssp-templates, where app-config.hub.yaml's catalog finds them.
#   hack/portal-image.sh
source "$(dirname "$0")/lib.sh"
need docker yarn kind rsync
app="$ROOT/portal/app"
version=$(python3 -c 'import yaml,sys; print(yaml.safe_load(open(sys.argv[1]))["spec"]["version"])' "$ROOT/modules/portal/package/module.yaml")
if [[ ! -d $app/node_modules ]]; then
  log "Installing the portal's dependencies"
  (cd "$app" && COREPACK_ENABLE_DOWNLOAD_PROMPT=0 yarn install --immutable >/dev/null)
fi
log "Building the portal (app and backend bundles)"
(cd "$app" && yarn tsc >/dev/null && yarn build:backend >/dev/null)
build="$ROOT/.local/portal-build"
rm -rf "${build:?}" && mkdir -p "$build/packages/backend"
rsync -a --exclude .yarn/cache --exclude .yarn/install-state.gz "$app/.yarn" "$build/"
cp "$app"/{.yarnrc.yml,backstage.json,yarn.lock,package.json} "$app"/app-config*.yaml "$build/"
rm -f "${build:?}"/*.local.yaml
cp -r "$app/packages/backend/dist" "$build/packages/backend/"
cp -r "$app/examples" "$build/examples" && cp -r "$ROOT/portal/templates" "$build/examples/ssp-templates"
log "Image ssp/ssp-module-portal:$version"
DOCKER_BUILDKIT=1 docker build -q -f "$app/packages/backend/Dockerfile" -t "ssp/ssp-module-portal:$version" "$build" >/dev/null
kind load docker-image "ssp/ssp-module-portal:$version" --name "$HUB_CLUSTER" >/dev/null
# The token the portal opens pull requests with: the local Gitea developer's.
source "$ROOT/.local/gitea.env"
hub create namespace ssp-module-portal --dry-run=client -o yaml | hub apply -f - >/dev/null
hub -n ssp-module-portal create secret generic ssp-portal-gitea --from-literal=token="$GITEA_DEVELOPER_TOKEN" \
  --dry-run=client -o yaml | hub apply -f - >/dev/null
log "Loaded into $HUB_CLUSTER; enable the portal module (modules/portal.yaml in the platform repository)"
