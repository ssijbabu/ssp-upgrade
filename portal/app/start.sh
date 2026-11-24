#!/usr/bin/env bash
# Starts Backstage against the local SSP hub: http://localhost:3001 (Gitea has 3000).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
"$here/sync-ssp-plugins.sh"
SSP_GITEA_TOKEN=$(sed -n 's/^GITEA_DEVELOPER_TOKEN=//p' "${SSP_REPO:-$here/../ssp}/.local/gitea.env")
export SSP_GITEA_TOKEN COREPACK_ENABLE_DOWNLOAD_PROMPT=0 BROWSER=none
cd "$here" && exec yarn start
