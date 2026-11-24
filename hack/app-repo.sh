#!/usr/bin/env bash
# Creates an application's repository in the local Gitea from fixtures/apps/<application> (or
# pushes the fixture again), with main protected like fleet-np: developer opens pull requests,
# ssp-admin approves.
#   hack/app-repo.sh checkout
# The Application's spec.repository.url is then http://gitea-http.gitea.svc.cluster.local:3000/ssp/<application>.git
source "$(dirname "$0")/lib.sh"
need git curl
app=${1:?usage: hack/app-repo.sh <application>}
[[ -d $ROOT/fixtures/apps/$app ]] || die "no fixture fixtures/apps/$app"
source "$ROOT/.local/gitea.env"
api="$GITEA_URL/api/v1"
call() { curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" -H 'Content-Type: application/json' "$@"; }

if ! call "$api/repos/${GITEA_ORG}/$app" >/dev/null 2>&1; then
  log "Creating repository ${GITEA_ORG}/$app"
  call -X POST "$api/orgs/${GITEA_ORG}/repos" -d "{\"name\": \"$app\", \"private\": false, \"default_branch\": \"main\"}" >/dev/null
  fresh=true
else
  fresh=false
fi
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
url="http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/$app.git"
if $fresh; then
  git -C "$work" init -q -b main
else
  git clone -q "$url" "$work"
fi
rsync -a --exclude .git "$ROOT/fixtures/apps/$app/" "$work/"
git -C "$work" add -A
if ! git -C "$work" diff --cached --quiet; then
  git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "Sync the $app fixture"
  git -C "$work" push -q "$url" main
  log "$app: pushed"
fi
if $fresh; then
  call -X PUT "$api/repos/${GITEA_ORG}/$app/collaborators/${GITEA_DEVELOPER}" -d '{"permission": "write"}' >/dev/null
  call -X POST "$api/repos/${GITEA_ORG}/$app/branch_protections" -d "{
    \"rule_name\": \"main\", \"enable_push\": true, \"enable_push_whitelist\": true,
    \"push_whitelist_usernames\": [\"${GITEA_ADMIN}\"], \"required_approvals\": 1,
    \"enable_approvals_whitelist\": true, \"approvals_whitelist_username\": [\"${GITEA_ADMIN}\"]}" >/dev/null
fi
log "Repository: ${GITEA_URL}/${GITEA_ORG}/$app (in the hub: http://gitea-http.gitea.svc.cluster.local:3000/${GITEA_ORG}/$app.git)"

# Builds start on push (plan week 10): a Flux Receiver makes Flux fetch the repository at once, and
# SSP then builds the new commit. Without it Flux polls every 30 seconds.
token=$(python3 -c 'import secrets; print(secrets.token_hex(20))')
hub -n flux-system create secret generic "receiver-app-$app" --from-literal=token="$token" --dry-run=client -o yaml | hub apply -f - >/dev/null
hub apply -f - >/dev/null <<YAML
apiVersion: notification.toolkit.fluxcd.io/v1
kind: Receiver
metadata: {name: app-$app, namespace: flux-system}
spec:
  type: generic
  secretRef: {name: receiver-app-$app}
  resources:
    - {apiVersion: source.toolkit.fluxcd.io/v1, kind: GitRepository, name: application, namespace: app-$app}
YAML
retry 60 bash -c "[[ -n \$(kubectl --context $HUB_CONTEXT -n flux-system get receiver app-$app -o jsonpath='{.status.webhookPath}') ]]"
path=$(hub -n flux-system get receiver "app-$app" -o jsonpath='{.status.webhookPath}')
hook="http://webhook-receiver.flux-system.svc.cluster.local$path"
if call "$api/repos/${GITEA_ORG}/$app/hooks" | grep -q "$path"; then
  log "Push webhook already set"
elif call -X POST "$api/repos/${GITEA_ORG}/$app/hooks" -d "{\"type\":\"gitea\",\"active\":true,\"events\":[\"push\"],\"config\":{\"url\":\"$hook\",\"content_type\":\"json\"}}" >/dev/null 2>&1; then
  log "Push webhook -> $hook"
else
  warn "Gitea refused the push webhook (it needs GITEA__webhook__ALLOWED_HOST_LIST, set for new hubs); Flux polls every 30 s instead"
fi
