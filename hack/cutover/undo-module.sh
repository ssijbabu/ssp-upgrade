#!/usr/bin/env bash
# Way back for step 3: the module lets go of everything (orphan: true keeps every object in place),
# then its file leaves the platform repository. Restart the old controllers if needed (undo-core.sh).
source "$(dirname "$0")/lib.sh"
module=${1:?usage: undo-module.sh <module>}
hub patch "modules.ssp.io/$module" --type merge -p '{"spec":{"orphan":true,"enabled":false}}' >/dev/null
hub wait "modules.ssp.io/$module" --for=jsonpath='{.status.phase}'=Pending --timeout=5m >/dev/null || warn "module $module still removing"
log "module $module released its objects; remove modules/$module.yaml from the platform repository"
