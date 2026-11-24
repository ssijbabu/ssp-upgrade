#!/usr/bin/env bash
# Step 5: objects stored as v1beta2 (the CRDs switch storage, then every object is rewritten).
source "$(dirname "$0")/lib.sh"
$PRINT && { echo "helm upgrade ssp-core charts/ssp-core -n ssp-system --reuse-values --set migrateStorage=true (with CRDs at --storage v1beta2)"; exit 0; }
crds=("$ROOT"/core/target/kubernetes/*.ssp.io-v1.yml)
python3 "$ROOT/hack/v1beta2-crds.py" "${crds[@]}" --legacy "$ROOT/config/crd-legacy" --out "$ROOT/charts/ssp-core/crds" --storage v1beta2 >/dev/null
hub apply --server-side --force-conflicts -f "$ROOT/charts/ssp-core/crds" >/dev/null
helm --kube-context "$HUB_CONTEXT" upgrade ssp-core "$ROOT/charts/ssp-core" -n ssp-system --reuse-values --set migrateStorage=true --wait >/dev/null
wait_bindings 300
