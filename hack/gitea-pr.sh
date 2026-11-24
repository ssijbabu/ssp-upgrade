#!/usr/bin/env bash
# The production side of the local Git host (plan week 12), idempotent:
#   - Gitea's signing key: Gitea signs merges, web edits and initial commits; pr-hub's Flux applies
#     releases-pr only at commits signed with it.
#   - Teams operators (user "operator") and platform-engineers (ssp-admin) in the ssp organisation.
#   - fleet-pr and releases-pr from fixtures/, with code owners and branch protection: merging
#     needs an Operator's approval; only ssp-admin may push directly (break-glass, and the
#     end-to-end test that shows such a push is not applied).
# Credentials go to .local/gitea.env (not committed).
source "$(dirname "$0")/lib.sh"
need kubectl git curl python3
envfile="$ROOT/.local/gitea.env"
source "$envfile"
api="http://localhost:${GITEA_HOST_PORT}/api/v1"
call() { curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" -H 'Content-Type: application/json' "$@"; }
exists() { curl -fsS -o /dev/null -H "Authorization: token $GITEA_ADMIN_TOKEN" "$1"; }

log "Gitea signing key"
hub -n gitea exec deploy/gitea -- sh -ec '
  export HOME=/var/lib/gitea/home GNUPGHOME=/var/lib/gitea/home/.gnupg
  mkdir -p "$HOME"
  if ! gpg --list-secret-keys gitea@ssp.local >/dev/null 2>&1; then
    gpg --batch --passphrase "" --quick-gen-key "Gitea <gitea@ssp.local>" ed25519 sign never 2>/dev/null
  fi
  id=$(gpg --list-secret-keys --with-colons gitea@ssp.local | awk -F: "/^sec/{print \$5; exit}")
  git config --global user.signingkey "$id"
  git config --global commit.gpgsign true
' >/dev/null

if [[ -z ${GITEA_OPERATOR_TOKEN:-} ]]; then
  log "Operator user"
  pw=$(python3 -c 'import secrets; print(secrets.token_urlsafe(18))')
  hub -n gitea exec deploy/gitea -- gitea --config /etc/gitea/app.ini admin user create \
    --username operator --password "$pw" --email operator@ssp.local --must-change-password=false >/dev/null
  token=$(curl -fsS -u "operator:$pw" -H 'Content-Type: application/json' -X POST "$api/users/operator/tokens" \
    -d "{\"name\": \"local-$(date +%s)\", \"scopes\": [\"all\"]}" | python3 -c 'import json,sys; print(json.load(sys.stdin)["sha1"])')
  printf 'GITEA_OPERATOR=operator\nGITEA_OPERATOR_PASSWORD=%s\nGITEA_OPERATOR_TOKEN=%s\n' "$pw" "$token" >> "$envfile"
fi

team() { # name, member
  local id
  id=$(call "$api/orgs/${GITEA_ORG}/teams/search?q=$1" | python3 -c 'import json,sys; d=json.load(sys.stdin)["data"]; print(d[0]["id"] if d else "")')
  if [[ -z $id ]]; then
    id=$(call -X POST "$api/orgs/${GITEA_ORG}/teams" -d "{\"name\": \"$1\", \"permission\": \"write\", \"units\": [\"repo.code\", \"repo.pulls\"]}" \
      | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
  fi
  call -X PUT "$api/teams/$id/members/$2" >/dev/null
}
team operators operator
team platform-engineers "$GITEA_ADMIN"

for repo in fleet-pr releases-pr; do
  exists "$api/repos/${GITEA_ORG}/$repo" && continue
  log "Loading fixture repository $repo"
  call -X POST "$api/orgs/${GITEA_ORG}/repos" -d "{\"name\": \"$repo\", \"private\": false, \"default_branch\": \"main\"}" >/dev/null
  work=$(mktemp -d)
  cp -R "$ROOT/fixtures/$repo/." "$work/"
  git -C "$work" init -q -b main
  git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" add -A
  git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "Initial $repo fixture"
  git -C "$work" push -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/${repo}.git" main
  rm -rf "$work"
  # A first commit through Gitea, which signs it: pr-hub's Flux starts from a signed commit.
  call -X POST "$api/repos/${GITEA_ORG}/$repo/contents/.signed" \
    -d "{\"branch\": \"main\", \"message\": \"Signed start\", \"content\": \"$(printf 'Commits Flux applies are signed by Gitea.\n' | base64 -w0)\"}" >/dev/null
  # Developers open pull requests; an Operator approves; only ssp-admin may push (break-glass).
  call -X PUT "$api/repos/${GITEA_ORG}/$repo/collaborators/${GITEA_DEVELOPER}" -d '{"permission": "write"}' >/dev/null
  call -X POST "$api/repos/${GITEA_ORG}/$repo/branch_protections" -d "{
    \"rule_name\": \"main\",
    \"enable_push\": true,
    \"enable_push_whitelist\": true,
    \"push_whitelist_usernames\": [\"${GITEA_ADMIN}\"],
    \"required_approvals\": 1,
    \"enable_approvals_whitelist\": true,
    \"approvals_whitelist_teams\": [\"operators\"],
    \"block_on_rejected_reviews\": true,
    \"dismiss_stale_approvals\": true
  }" >/dev/null
done
# The teams work on the production repositories (approve, merge).
for repo in fleet-pr releases-pr; do
  for t in operators platform-engineers; do
    id=$(call "$api/orgs/${GITEA_ORG}/teams/search?q=$t" | python3 -c 'import json,sys; print(json.load(sys.stdin)["data"][0]["id"])')
    call -X PUT "$api/teams/$id/repos/${GITEA_ORG}/$repo" >/dev/null
  done
  # Gitea keeps only whitelist teams that can access the repository: set them now.
  call -X PATCH "$api/repos/${GITEA_ORG}/$repo/branch_protections/main" \
    -d '{"enable_approvals_whitelist": true, "approvals_whitelist_teams": ["operators"]}' >/dev/null
done
log "fleet-pr and releases-pr ready (Operator approval required; merges signed by Gitea)"
