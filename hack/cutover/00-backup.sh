#!/usr/bin/env bash
# Step 0: backup, and the list of bindings that are not Ready before anything changes.
source "$(dirname "$0")/lib.sh"
dir=${1:?usage: 00-backup.sh <directory>}
"$ROOT/hack/backup.sh" "$dir"
not_ready > "$dir/not-ready-before.txt" || true
log "backup in $dir; $(wc -l < "$dir/not-ready-before.txt") binding(s) were not Ready before the cut-over"
