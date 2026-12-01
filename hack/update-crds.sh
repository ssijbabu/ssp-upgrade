#!/usr/bin/env bash
# Builds core and writes its CRDs (v1alpha1 and v1beta1 served; v1beta2) to charts/ssp-core/crds.
source "$(dirname "$0")/lib.sh"
cd "$ROOT"
./mvnw -q -pl core -am -DskipTests -Dspotless.check.skip=true package
tools/ssp-module/ssp-module core-chart >/dev/null
log "CRDs updated in charts/ssp-core/crds"
