#!/usr/bin/env bash
# Starts the portal against the local SSP hub: http://localhost:3001 (Gitea has 3000).
# The SSP plugins are workspace packages in plugins/, so edits show up without copying anything.
# Pull requests go through the hub's Git provider modules (ADR-015): no Git token here.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
cd "$here"
export COREPACK_ENABLE_DOWNLOAD_PROMPT=0 BROWSER=none
[[ -d node_modules ]] || yarn install --immutable
exec yarn start
