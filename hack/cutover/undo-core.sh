#!/usr/bin/env bash
# Way back for steps 1 and 6: the earlier controllers run again; core's Deployment stops. CRDs and
# objects stay (v1beta1 is still served and stored until step 5).
source "$(dirname "$0")/lib.sh"
hub -n ssp-system scale deploy/ssp-core --replicas=0 >/dev/null
hub -n ssp-system scale deploy/ssp-controllers --replicas=2 >/dev/null
hub -n ssp-system rollout status deploy/ssp-controllers --timeout=300s >/dev/null
log "the earlier controllers run again"
