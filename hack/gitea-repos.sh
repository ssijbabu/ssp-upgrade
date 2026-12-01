#!/usr/bin/env bash
# The local Gitea's organisations, users, teams and SSP's repositories (ADR-015), idempotent (was
# hack/gitea-pr.sh, plan week 12):
#   - Gitea's signing key: Gitea signs merges, web edits and API commits; the production hub applies
#     fleet/pr/ and releases-pr only at commits signed with it.
#   - Users operator (approves production changes) and ssp-bot (the git-gitea provider's token: it
#     opens the portal's pull requests and posts the ssp/approval check); their tokens go to
#     .local/gitea.env (not committed).
#   - Organisations ssp (SSP's repositories, the fixture applications) and labs (a second Git host,
#     ADR-015 decision 4); ssp-bot owns both.
#   - Teams operators (operator) and platform-engineers (ssp-admin).
#   - Repositories platform, fleet (np/ and pr/) and releases-pr from fixtures/ when missing, with the
#     approval rules of fixtures/platform/git-hosts/platform-repositories.yaml as Gitea can hold them:
#       platform     a platform engineer approves (Gitea enforces it)
#       fleet        an Operator or platform engineer approves, and the ssp/approval check decides
#                    per folder (np/: platform engineers; pr/: either)
#       releases-pr  an Operator approves (Gitea enforces it)
#     Only ssp-admin may push to main (break-glass, and the end-to-end tests); rebase merges are off
#     on fleet and releases-pr, because Gitea does not sign them as merges.
source "$(dirname "$0")/lib.sh"
need kubectl git curl python3
envfile="$ROOT/.local/gitea.env"
source "$envfile"
api="http://localhost:${GITEA_HOST_PORT}/api/v1"
call() { curl -fsS -H "Authorization: token $GITEA_ADMIN_TOKEN" -H 'Content-Type: application/json' "$@"; }
exists() { curl -fs -o /dev/null -H "Authorization: token $GITEA_ADMIN_TOKEN" "$1"; }
json() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }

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

user() { # name, env prefix
  local name=$1 prefix=$2 token_var="${2}_TOKEN"
  [[ -n ${!token_var:-} ]] && return 0
  log "User $name"
  local pw token
  pw=$(python3 -c 'import secrets; print(secrets.token_urlsafe(18))')
  hub -n gitea exec deploy/gitea -- gitea --config /etc/gitea/app.ini admin user create \
    --username "$name" --password "$pw" --email "$name@ssp.local" --must-change-password=false >/dev/null
  token=$(curl -fsS -u "$name:$pw" -H 'Content-Type: application/json' -X POST "$api/users/$name/tokens" \
    -d "{\"name\": \"local-$(date +%s)\", \"scopes\": [\"all\"]}" | json 'd["sha1"]')
  printf '%s=%s\n%s_PASSWORD=%s\n%s_TOKEN=%s\n' "$prefix" "$name" "$prefix" "$pw" "$prefix" "$token" >> "$envfile"
  printf -v "$token_var" '%s' "$token"
}
user operator GITEA_OPERATOR
user ssp-bot GITEA_BOT

for org in "$GITEA_ORG" labs; do
  exists "$api/orgs/$org" || call -X POST "$api/orgs" -d "{\"username\": \"$org\", \"visibility\": \"public\"}" >/dev/null
  # ssp-bot owns the organisation: it reads branch rules and teams, opens pull requests and posts
  # commit statuses there (the git-gitea provider, ADR-015).
  owners=$(call "$api/orgs/$org/teams/search?q=Owners" | json 'd["data"][0]["id"]')
  call -X PUT "$api/teams/$owners/members/ssp-bot" >/dev/null
done

team() { # name, member: the team's id
  local id
  id=$(call "$api/orgs/${GITEA_ORG}/teams/search?q=$1" | json 'next((t["id"] for t in d["data"] if t["name"] == "'"$1"'"), "")')
  if [[ -z $id ]]; then
    id=$(call -X POST "$api/orgs/${GITEA_ORG}/teams" -d "{\"name\": \"$1\", \"permission\": \"write\", \"units\": [\"repo.code\", \"repo.pulls\"]}" | json 'd["id"]')
  fi
  call -X PUT "$api/teams/$id/members/$2" >/dev/null
  echo "$id"
}
operators=$(team operators operator)
engineers=$(team platform-engineers "$GITEA_ADMIN")

# A commit through Gitea's API, which Gitea signs: the production hub starts from a signed commit.
signed_head() { # repo
  local verified
  verified=$(call "$api/repos/${GITEA_ORG}/$1/commits?limit=1&sha=main" | json 'd[0]["commit"]["verification"]["verified"]')
  [[ $verified == True ]] && return 0
  local sha
  sha=$( (curl -fsS "$api/repos/${GITEA_ORG}/$1/contents/.signed?ref=main" | json 'd["sha"]') 2>/dev/null || true)
  local body="{\"branch\": \"main\", \"message\": \"Signed start\", \"content\": \"$(printf 'Commits production applies are signed by Gitea (%s).\n' "$(date -u +%FT%TZ)" | base64 -w0)\"${sha:+, \"sha\": \"$sha\"}}"
  if [[ -n $sha ]]; then call -X PUT "$api/repos/${GITEA_ORG}/$1/contents/.signed" -d "$body" >/dev/null
  else call -X POST "$api/repos/${GITEA_ORG}/$1/contents/.signed" -d "$body" >/dev/null; fi
}

# Repositories from fixtures/ when missing (fixtures/<dir>).
for entry in platform:platform fleet:fleet releases-pr:releases-pr; do
  repo=${entry%%:*}; dir=${entry##*:}
  exists "$api/repos/${GITEA_ORG}/$repo" && continue
  log "Loading fixture repository $repo"
  call -X POST "$api/orgs/${GITEA_ORG}/repos" -d "{\"name\": \"$repo\", \"private\": false, \"default_branch\": \"main\"}" >/dev/null
  work=$(mktemp -d)
  cp -R "$ROOT/fixtures/$dir/." "$work/"
  git -C "$work" init -q -b main
  git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" add -A
  git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "Initial $repo fixture"
  git -C "$work" push -q "http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/${repo}.git" main
  rm -rf "$work"
done

protect() { # repo, JSON of the rule's settings
  local base="$api/repos/${GITEA_ORG}/$1/branch_protections"
  local rule="{\"rule_name\": \"main\", \"enable_push\": true, \"enable_push_whitelist\": true,
    \"push_whitelist_usernames\": [\"${GITEA_ADMIN}\"], \"required_approvals\": 1,
    \"enable_approvals_whitelist\": true, \"approvals_whitelist_username\": [],
    \"block_on_rejected_reviews\": true, \"dismiss_stale_approvals\": true, $2}"
  if exists "$base/main"; then call -X PATCH "$base/main" -d "$rule" >/dev/null
  else call -X POST "$base" -d "$rule" >/dev/null; fi
}
for repo in platform fleet releases-pr; do
  # Developers open pull requests (the portal's as ssp-bot, the CLI's as themselves).
  call -X PUT "$api/repos/${GITEA_ORG}/$repo/collaborators/${GITEA_DEVELOPER}" -d '{"permission": "write"}' >/dev/null
  # Gitea keeps only approvers whose team can access the repository: give the teams access first.
  call -X PUT "$api/teams/$engineers/repos/${GITEA_ORG}/$repo" >/dev/null
  [[ $repo != platform ]] && call -X PUT "$api/teams/$operators/repos/${GITEA_ORG}/$repo" >/dev/null
  [[ $repo != platform ]] && call -X PATCH "$api/repos/${GITEA_ORG}/$repo" \
    -d '{"allow_rebase": false, "allow_rebase_explicit": false}' >/dev/null
done
protect platform '"approvals_whitelist_teams": ["platform-engineers"], "enable_status_check": false'
protect fleet '"approvals_whitelist_teams": ["operators", "platform-engineers"], "enable_status_check": true, "status_check_contexts": ["ssp/approval"]'
protect releases-pr '"approvals_whitelist_teams": ["operators"], "enable_status_check": false'
signed_head fleet
signed_head releases-pr
log "Gitea repositories ready: platform, fleet (np/, pr/), releases-pr; organisations ${GITEA_ORG} and labs"
