#!/usr/bin/env bash
# Step 7: after 24 hours without v1alpha1 clients (check the audit log), the legacy objects of kinds
# that moved to module groups go (orphan: what they made stays; the module's copies own it now),
# and ssp.io/v1alpha1 stops being served.
source "$(dirname "$0")/lib.sh"
for kind in kubernetesclusters clustertypes buildruns buildtemplates clusterendpointtypes resources clusterresourcetypes; do
  if $PRINT; then echo "kubectl delete $kind.ssp.io --all -A --cascade=orphan; kubectl delete crd $kind.ssp.io"; continue; fi
  hub get crd "$kind.ssp.io" >/dev/null 2>&1 || continue
  hub delete "$kind.ssp.io" --all -A --cascade=orphan --wait=false >/dev/null || true
  hub delete crd "$kind.ssp.io" --wait=false >/dev/null || true
done
log "legacy kinds removed; next: drop v1alpha1 from served versions in hack/v1beta2-crds.py"
