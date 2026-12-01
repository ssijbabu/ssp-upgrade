#!/usr/bin/env bash
# Runs Gitea on the hub and loads the fixture repositories (platform, fleet, releases-pr) into it
# (hack/gitea-repos.sh). Users: ssp-admin (owns the ssp organisation; may push to main), developer
# (opens pull requests), operator and ssp-bot (gitea-repos.sh). Their passwords and API tokens are
# written to .local/gitea.env, which is not committed. Local development only.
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
  "$ROOT/hack/gitea-repos.sh"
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
# Repositories, teams, approval rules, the second organisation and the provider's bot user.
"$ROOT/hack/gitea-repos.sh"
log "Gitea ready at http://localhost:${GITEA_HOST_PORT} (credentials in $envfile)"
