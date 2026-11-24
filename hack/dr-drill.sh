#!/usr/bin/env bash
# Disaster recovery drill (plan week 25, day 123): rebuild a hub from Git and its identity backup.
#   1. back up (hack/backup.sh), 2. delete the hub, 3. restore the identity roots, 4. hack/kind-up.sh,
#   5. push the repositories back, 6. wait for Flux and SSP, 7. compare with the snapshot.
# The managed clusters keep running throughout: OCM agents keep their work, and Cluster API adopts
# them again by name. Destroys the hub: run it on a machine whose hub you can lose.
#   SSP_DR_CONFIRM=yes hack/dr-drill.sh
source "$(dirname "$0")/lib.sh"
need kind kubectl
[[ ${SSP_DR_CONFIRM:-} == yes ]] || die "this deletes the $HUB_CLUSTER hub; set SSP_DR_CONFIRM=yes"
backup=$(mktemp -d)
start=$SECONDS
"$ROOT/hack/backup.sh" "$backup"
names() { hub get "$1.ssp.io" -A -o jsonpath='{range .items[*]}{.metadata.namespace}/{.metadata.name}{"\n"}{end}' | sort; }
for k in kubernetesclusters applications releasebindings; do names "$k" > "$backup/before-$k.txt"; done
log "Deleting the hub $HUB_CLUSTER"
kind delete cluster --name "$HUB_CLUSTER"
"$ROOT/hack/restore.sh" "$backup" --identity
"$ROOT/hack/kind-up.sh"
"$ROOT/hack/restore.sh" "$backup" --git
log "Waiting for Flux and SSP to bring everything back"
for i in $(seq 60); do
  ok=true
  for k in kubernetesclusters applications releasebindings; do
    names "$k" > "$backup/after-$k.txt"
    cmp -s "$backup/before-$k.txt" "$backup/after-$k.txt" || ok=false
  done
  $ok && break
  sleep 30
done
for k in kubernetesclusters applications releasebindings; do
  diff -u "$backup/before-$k.txt" "$backup/after-$k.txt" || die "$k differ after the restore"
done
log "Hub rebuilt from Git and the identity backup in $(( (SECONDS - start) / 60 )) minutes; the backup is in $backup"
