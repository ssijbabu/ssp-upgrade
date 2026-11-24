#!/usr/bin/env bash
# Step 3: one module takes over its part. Objects that exist (add-on templates, platform kinds,
# CRDs, the observe and SPIRE stacks) are adopted by its chart; then modules/<name>.yaml (with
# adopt: true) is added to the platform repository and the module manager installs the rest.
source "$(dirname "$0")/lib.sh"
module=${1:?usage: 03-module.sh <module>}
release=ssp-module-$module
ns=ssp-module-$module
pkg="$ROOT/modules/$module/package"
[[ -f $pkg/module.yaml ]] || die "no module $module"
# CRDs the module owns, add-on templates and platform kinds it brings.
for crd in $(python3 -c 'import sys,yaml; d=yaml.safe_load(open(sys.argv[1])); print(" ".join((d["spec"].get("planes",{}).get("control") or {}).get("crds",[])))' "$pkg/module.yaml"); do
  adopt crd "$crd" - "$release" "$ns"
done
if $PRINT; then
  echo "# then add modules/$module.yaml (spec.adopt: true) to the platform repository"
  exit 0
fi
hub create namespace "$ns" --dry-run=client -o yaml | hub apply -f - >/dev/null
set -a; source "$ROOT/.local/gitea.env"; set +a
work=$(mktemp -d)
git clone -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/ssp/platform.git" "$work"
mkdir -p "$work/modules"
cp "$ROOT/fixtures/platform/modules/$module.yaml" "$work/modules/$module.yaml"
grep -q '^  adopt:' "$work/modules/$module.yaml" || echo "  adopt: true" >> "$work/modules/$module.yaml"
grep -q "  - $module.yaml" "$work/modules/kustomization.yaml" 2>/dev/null || echo "  - $module.yaml" >> "$work/modules/kustomization.yaml"
git -C "$work" add -A
git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -qm "Cut-over: module $module" || true
git -C "$work" push -q origin main
rm -rf "$work"
log "waiting for module $module"
hub wait "modules.ssp.io/$module" --for=jsonpath='{.status.phase}'=Ready --timeout=15m >/dev/null || die "module $module is not Ready: kubectl get module $module -o yaml"
wait_bindings 300
