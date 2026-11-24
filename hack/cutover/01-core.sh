#!/usr/bin/env bash
# Steps 1 and 6: the core chart adopts what deploy-ssp.sh installed (service account, RBAC, webhook
# certificate, PDB, roles, policies) and replaces the ssp-controllers Deployment by ssp-core, with
# the module switches of the old image no longer needed: modules come next, one by one.
source "$(dirname "$0")/lib.sh"
release=ssp-core
for obj in "issuer ssp-selfsigned ssp-system" "certificate ssp-webhook-ca ssp-system" "issuer ssp-webhook-ca ssp-system" \
           "certificate ssp-webhook ssp-system" "poddisruptionbudget ssp-controllers ssp-system" \
           "clusterrole ssp-application-team -" "clusterrole ssp-platform-engineer -" "clusterrole ssp-viewer -" \
           "clusterrolebinding ssp-platform-engineers -" "clusterrolebinding ssp-viewers -" \
           "clusterrolebinding ssp-viewers-kubernetes-view -" "clusterrole ssp-flux-application -" \
           "validatingadmissionpolicy ssp-app-namespace-delivery -" "validatingadmissionpolicybinding ssp-app-namespace-delivery -"; do
  # shellcheck disable=SC2086
  adopt $obj "$release" ssp-system
done
for crd in $(hub get crd -o name | sed 's|.*/||' | grep '\.ssp\.io$'); do
  adopt crd "$crd" - "$release" ssp-system
done
$PRINT && { echo "helm upgrade --install ssp-core charts/ssp-core -n ssp-system --set adopt=true"; exit 0; }
"$ROOT/hack/deploy-core.sh"
# The old controllers stop reconciling once core runs; module code in them is replaced by modules.
hub -n ssp-system scale deploy/ssp-controllers --replicas=0 >/dev/null 2>&1 || true
hub delete validatingwebhookconfiguration ssp-releasebindings --ignore-not-found >/dev/null
wait_bindings 600
