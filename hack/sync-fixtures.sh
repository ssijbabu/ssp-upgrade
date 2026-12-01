#!/usr/bin/env bash
# Pushes the current fixtures/<repo> content to the local Gitea as a new commit on main, so a
# running hub picks up fixture changes without being rebuilt.
#   hack/sync-fixtures.sh [platform|fleet|releases-pr ...]   (default: platform)
# platform is pushed (the hubs apply it as it is). fleet and releases-pr are committed through
# Gitea's API instead, which Gitea signs: the production hub applies only signed commits there
# (ADR-015), so a plain push would stop it. Files the fixture does not have stay (for example
# cluster requests added in Gitea).
source "$(dirname "$0")/lib.sh"
need git python3
[[ -f $ROOT/.local/gitea.env ]] || die "run hack/kind-up.sh first"
source "$ROOT/.local/gitea.env"

repos=("$@"); [[ ${#repos[@]} -eq 0 ]] && repos=(platform)
for repo in "${repos[@]}"; do
  [[ -d $ROOT/fixtures/$repo ]] || die "no fixtures/$repo"
  if [[ $repo == platform ]]; then
    work=$(mktemp -d)
    url="http://${GITEA_ADMIN}:${GITEA_ADMIN_TOKEN}@localhost:${GITEA_HOST_PORT}/${GITEA_ORG}/${repo}.git"
    git clone -q "$url" "$work"
    rsync -a --delete --exclude .git "$ROOT/fixtures/$repo/" "$work/"
    git -C "$work" add -A
    if git -C "$work" diff --cached --quiet; then
      log "$repo: no changes"
    else
      git -C "$work" -c user.name="$GITEA_ADMIN" -c user.email="${GITEA_ADMIN}@ssp.local" commit -q -m "Sync $repo fixture"
      git -C "$work" push -q origin main
      log "$repo: pushed"
    fi
    rm -rf "$work"
    continue
  fi
  # One signed commit through the API with every file that differs.
  python3 - "$ROOT/fixtures/$repo" "http://localhost:${GITEA_HOST_PORT}/api/v1/repos/${GITEA_ORG}/$repo" "$GITEA_ADMIN_TOKEN" "$repo" <<'PY'
import base64, json, os, sys, urllib.error, urllib.request
root, api, token, repo = sys.argv[1:]
def call(method, path, body=None):
    req = urllib.request.Request(api + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={'Authorization': f'token {token}', 'Content-Type': 'application/json'})
    try:
        with urllib.request.urlopen(req) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise SystemExit(f'{repo}: {method} {path}: {e.code} {e.read().decode()}')
files = []
for d, _, names in os.walk(root):
    for n in sorted(names):
        full = os.path.join(d, n)
        path = os.path.relpath(full, root)
        content = open(full, 'rb').read()
        current = call('GET', f'/contents/{path}?ref=main')
        if current and base64.b64decode(current['content']) == content:
            continue
        op = {'operation': 'update' if current else 'create', 'path': path, 'content': base64.b64encode(content).decode()}
        if current:
            op['sha'] = current['sha']
        files.append(op)
if not files:
    print(f'\033[1;34m==>\033[0m {repo}: no changes')
else:
    call('POST', '/contents', {'branch': 'main', 'message': f'Sync {repo} fixture', 'files': files})
    print(f'\033[1;34m==>\033[0m {repo}: {len(files)} files committed (signed by Gitea)')
PY
done
kubectl --context "$HUB_CONTEXT" -n flux-system annotate gitrepository --all \
  reconcile.fluxcd.io/requestedAt="$(date +%s)" --overwrite >/dev/null
