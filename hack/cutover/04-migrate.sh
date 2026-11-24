#!/usr/bin/env bash
# Step 4: repositories in the v1beta2 layout (one pull request each; tools/migrate/v1beta2.py),
# after the modules created their policy objects and moved their kinds (they do at start).
source "$(dirname "$0")/lib.sh"
[[ $# -gt 0 ]] || die "usage: 04-migrate.sh <checkout>... (application, platform and fleet repositories)"
for repo in "$@"; do
  python3 "$ROOT/tools/migrate/v1beta2.py" "$repo"
  if ! $PRINT; then
    git -C "$repo" checkout -qb ssp-v1beta2 2>/dev/null || git -C "$repo" checkout -q ssp-v1beta2
    git -C "$repo" add -A
    git -C "$repo" -c user.name=ssp-cutover -c user.email=ssp-cutover@ssp.local commit -qm "Move to ssp.io/v1beta2 (module sections)" || true
    log "$repo: branch ssp-v1beta2 ready; push it and open a pull request"
  fi
done
