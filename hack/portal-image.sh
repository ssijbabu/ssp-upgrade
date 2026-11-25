#!/usr/bin/env bash
# Builds the portal module's image (ssp/ssp-module-portal:<version>) from portal/app and the SSP
# plugins, using a Backstage workspace that has its dependencies installed (node_modules): by
# default ../ssp-backstage next to the SSP checkouts. Nothing in that workspace is changed: the
# build runs in .local/portal-build with the workspace's dependencies linked, and this checkout's
# plugins (never the workspace's own copies) as @internal/plugin-ssp and plugin-ssp-backend.
#   hack/portal-image.sh [backstage-workspace]
source "$(dirname "$0")/lib.sh"
need docker yarn kind rsync
workspace=${1:-$ROOT/../../ssp-backstage}
[[ -d $workspace/node_modules ]] || die "$workspace has no node_modules (yarn install there first)"
version=$(python3 -c 'import yaml,sys; print(yaml.safe_load(open(sys.argv[1]))["spec"]["version"])' "$ROOT/modules/portal/package/module.yaml")
build="$ROOT/.local/portal-build"
mkdir -p "$build/plugins"
rsync -a --delete --exclude node_modules --exclude dist --exclude dist-types \
  --exclude 'packages/*/dist' "$ROOT/portal/app/" "$build/"
for p in ssp ssp-backend; do
  rsync -a --delete --exclude node_modules --exclude dist --exclude dist-types "$ROOT/backstage/plugins/$p/" "$build/plugins/$p/"
done
cp -r "$workspace/.yarn" "$workspace/.yarnrc.yml" "$workspace/yarn.lock" "$build/"
# The SSP templates, where app-config.hub.yaml's catalog finds them (the image copies examples/).
mkdir -p "$build/examples" && rm -rf "$build/examples/ssp-templates" && cp -r "$ROOT/backstage/templates" "$build/examples/ssp-templates"
# The workspace's dependencies, but not its own SSP plugins: its node_modules/@internal links to
# the workspace's plugins/, which would bundle those instead of this checkout's.
ws="$(cd "$workspace" && pwd)"
rm -rf "$build/node_modules" && mkdir -p "$build/node_modules/@internal"
for entry in "$ws/node_modules"/* "$ws/node_modules"/.[!.]*; do
  [[ -e $entry && $(basename "$entry") != "@internal" ]] && ln -s "$entry" "$build/node_modules/$(basename "$entry")"
done
ln -s ../../plugins/ssp "$build/node_modules/@internal/plugin-ssp"
ln -s ../../plugins/ssp-backend "$build/node_modules/@internal/plugin-ssp-backend"
for pkg in app backend; do
  [[ -d $ws/packages/$pkg/node_modules ]] && ln -sfn "$ws/packages/$pkg/node_modules" "$build/packages/$pkg/node_modules"
done
log "Building the portal (app and backend bundles)"
(cd "$build" && yarn tsc >/dev/null && yarn build:backend >/dev/null)
log "Image ssp/ssp-module-portal:$version"
DOCKER_BUILDKIT=1 docker build -q -f "$build/packages/backend/Dockerfile" -t "ssp/ssp-module-portal:$version" "$build" >/dev/null
kind load docker-image "ssp/ssp-module-portal:$version" --name "$HUB_CLUSTER" >/dev/null
# The token the portal opens pull requests with: the local Gitea developer's.
source "$ROOT/.local/gitea.env"
hub create namespace ssp-module-portal --dry-run=client -o yaml | hub apply -f - >/dev/null
hub -n ssp-module-portal create secret generic ssp-portal-gitea --from-literal=token="$GITEA_DEVELOPER_TOKEN" \
  --dry-run=client -o yaml | hub apply -f - >/dev/null
log "Loaded into $HUB_CLUSTER; enable the portal module (modules/portal.yaml in the platform repository)"
