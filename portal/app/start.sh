#!/usr/bin/env bash
# Starts the portal against the local SSP hub: http://localhost:3001 (Gitea has 3000).
# The SSP plugins are workspace packages in plugins/, so edits show up without copying anything.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"
cd "$here"
export COREPACK_ENABLE_DOWNLOAD_PROMPT=0 BROWSER=none
[[ -d node_modules ]] || yarn install --immutable
SSP_GITEA_TOKEN=$(sed -n 's/^GITEA_DEVELOPER_TOKEN=//p' "$repo/.local/gitea.env")
export SSP_GITEA_TOKEN
exec yarn start
