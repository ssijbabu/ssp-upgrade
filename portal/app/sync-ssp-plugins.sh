#!/usr/bin/env bash
# Copies the SSP portal from the ssp repository (its source) into this Backstage app: the plugins,
# and the app files SSP changes (app/ in ssp/backstage: App.tsx, the persona sidebar, local config).
# Symlinks do not work: TypeScript, webpack and Node resolve them to the ssp repo, which has no node_modules.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="${SSP_REPO:-$here/../ssp}/backstage"
for p in ssp ssp-backend; do
  rsync -a --delete --exclude node_modules --exclude dist --exclude dist-types "$src/plugins/$p/" "$here/plugins/$p/"
done
rsync -a "$src/app/" "$here/"
echo "synced plugins ssp, ssp-backend and the app files from $src"
