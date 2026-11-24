#!/usr/bin/env bash
# Way back for step 5: v1beta1 stored again (both versions stay served; the webhook converts).
source "$(dirname "$0")/lib.sh"
crds=("$ROOT"/core/target/kubernetes/*.ssp.io-v1.yml)
python3 "$ROOT/hack/v1beta2-crds.py" "${crds[@]}" --legacy "$ROOT/config/crd-legacy" --out "$ROOT/charts/ssp-core/crds" --storage v1beta1 >/dev/null
hub apply --server-side --force-conflicts -f "$ROOT/charts/ssp-core/crds" >/dev/null
log "storage is v1beta1 again"
