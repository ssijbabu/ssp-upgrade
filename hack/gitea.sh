#!/usr/bin/env bash
# Runs Gitea on the hub and loads the fixture repositories (platform, fleet-np) into it.
# Users: ssp-admin (owns the ssp organisation; may push to main) and developer (opens pull
# requests). Their passwords and API tokens are written to .local/gitea.env, which is not
# committed. Local development only.
source "$(dirname "$0")/lib.sh"
need kubectl git curl python3

# Gitea keeps its data on an emptyDir: changing the running Deployment would restart it and lose
# every repository. It is only installed when missing; to change it, recreate the hub.
if ! hub -n gitea get deploy gitea >/dev/null 2>&1; then
  sed -e "s|GITEA_IMAGE|${GITEA_IMAGE}|" -e "s|GITEA_HOST_PORT|${GITEA_HOST_PORT}|" -e "s|GITEA_NODE_PORT|${GITEA_NODE_PORT}|" \
    "$ROOT/hack/manifests/gitea.yaml" | hub apply -f - >/dev/null
fi
log "Waiting for Gitea"
hub -n gitea rollout status deploy/gitea --timeout=300s >/dev/null
api="http://localhost:${GITEA_HOST_PORT}/api/v1"
retry 120 curl -fsS "$api/version"

mkdir -p "$ROOT/.local"
envfile="$ROOT/.local/gitea.env"
if [[ -f $envfile ]] && curl -fsS -H "Authorization: token $(. "$envfile"; echo "$GITEA_ADMIN_TOKEN")" "$api/user" >/dev/null 2>&1; then
  log "Gitea already initialised"
  "$ROOT/hack/gitea-pr.sh"
  exit 0
fi

gen() { python3 -c 'import secrets; print(secrets.token_urlsafe(18))'; }
admin_pw=$(gen); dev_pw=$(gen)
gitea_cli() { hub -n gitea exec deploy/gitea -- gitea --config /etc/gitea/app.ini "$@"; }
gitea_cli admin user create --admin --username "$GITEA_ADMIN" --password "$admin_pw" \
  --email "${GITEA_ADMIN}@ssp.local" --must-change-password=false >/dev/null
gitea_cli admin user create --username "$GITEA_DEVELOPER" --password "$dev_pw" \
  --email "${GITEA_DEVELOPER}@ssp.local" --must-change-password=false >/dev/null

token() {
  curl -fsS -u "$1:$2" -H 'Content-Type: application/json' -X POST "$api/users/$1/tokens" \
    -d "{\"name\": \"local-$(date +%s)\", \"scopes\": [\"all\"]}" | python3 -c 'import json,sys; print(json.load(sys.stdin)["sha1"])'
}
admin_token=$(token "$GITEA_ADMIN" "$admin_pw")
dev_token=$(token "$GITEA_DEVELOPER" "$dev_pw")
cat > "$envfile" <<ENV
# Local Gitea credentials, written by hack/gitea.sh. Not committed.
GITEA_URL=http://localhost:${GITEA_HOST_PORT}
GITEA_ADMIN=${GITEA_ADMIN}
GITEA_ADMIN_PASSWORD=${admin_pw}
GITEA_ADMIN_TOKEN=${admin_token}
GITEA_DEVELOPER=${GITEA_DEVELOPER}
GITEA_DEVELOPER_PASSWORD=${dev_pw}
GITEA_DEVELOPER_TOKEN=${dev_token}
ENV
chmod 600 "$envfile"

call() { curl -fsS -H "Authorization: token $admin_token" -H 'Content-Type: application/json' "$@" >/dev/null; }
exists() { curl -fsS -o /dev/null -H "Authorization: token $admin_token" "$1"; }
call -X POST "$api/orgs" -d "{\"username\": \"${GITEA_ORG}\", \"visibility\": \"public\"}"
for repo in platform fleet-np; do
  log "Loading fixture repository $repo"
  call -X POST "$api/orgs/${GITEA_ORG}/repos" -d "{\"name\": \"$repo\", \"private\": false, \"default_branch\": \"main\"}"
  work=$(mktemp -d)
  cp -R "$ROOT/fixtures/$repo/." "$work/"
  git -C "$work" init -q -b main
  git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" add -A
  git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "Initial $repo fixture"
  git -C "$work" push -q "http://${GITEA_ADMIN}:${admin_token}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/${repo}.git" main
  rm -rf "$work"
done

# Developers change fleet-np and platform through pull requests (the portal's templates open them);
# one approval is required. ssp-admin stands in for the platform engineers who review and merge,
# and may push directly (the end-to-end tests do).
for repo in fleet-np platform; do
  call -X PUT "$api/repos/${GITEA_ORG}/$repo/collaborators/${GITEA_DEVELOPER}" -d '{"permission": "write"}'
  exists "$api/repos/${GITEA_ORG}/$repo/branch_protections/main" && continue
  call -X POST "$api/repos/${GITEA_ORG}/$repo/branch_protections" -d "{
    \"rule_name\": \"main\",
    \"enable_push\": true,
    \"enable_push_whitelist\": true,
    \"push_whitelist_usernames\": [\"${GITEA_ADMIN}\"],
    \"required_approvals\": 1,
    \"enable_approvals_whitelist\": true,
    \"approvals_whitelist_username\": [\"${GITEA_ADMIN}\"]
  }"
done
log "Gitea ready at http://localhost:${GITEA_HOST_PORT} (credentials in $envfile)"
"$ROOT/hack/gitea-pr.sh"
