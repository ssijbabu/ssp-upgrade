#!/usr/bin/env bash
# Builds the controllers and copies the generated CRDs to config/crd for review.
source "$(dirname "$0")/lib.sh"
cd "$ROOT"
./mvnw -q -pl controllers -am -DskipTests -Dspotless.check.skip=true package
cp controllers/target/kubernetes/*.ssp.io-v1.yml config/crd/
python3 hack/beta-crds.py config/crd/*.ssp.io-v1.yml
log "CRDs updated in config/crd"
