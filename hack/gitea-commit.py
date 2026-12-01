#!/usr/bin/env python3
"""One commit to main of a local Gitea repository through its API, which Gitea signs (ADR-015: the
production hub applies only signed commits of fleet and releases-pr, so scripts never push there).

    hack/gitea-commit.py <repo> <message> [--put <path>=<local file>]... [--delete <path>]...

Reads GITEA_URL, GITEA_ORG and GITEA_ADMIN_TOKEN from the environment (.local/gitea.env). Files that
already hold the content, and deletions of missing files, are left out; nothing left: no commit.
"""
import argparse
import base64
import json
import os
import sys
import urllib.error
import urllib.request

ap = argparse.ArgumentParser()
ap.add_argument('repo')
ap.add_argument('message')
ap.add_argument('--put', action='append', default=[])
ap.add_argument('--delete', action='append', default=[])
a = ap.parse_args()
api = f"{os.environ['GITEA_URL'].rstrip('/')}/api/v1/repos/{os.environ.get('GITEA_ORG', 'ssp')}/{a.repo}"
token = os.environ['GITEA_ADMIN_TOKEN']


def call(method, path, body=None):
    req = urllib.request.Request(api + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={'Authorization': f'token {token}', 'Content-Type': 'application/json'})
    try:
        with urllib.request.urlopen(req) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 404 and method == 'GET':
            return None
        sys.exit(f'{a.repo}: {method} {path}: {e.code} {e.read().decode()}')


files = []
for spec in a.put:
    path, local = spec.split('=', 1)
    content = open(local, 'rb').read()
    current = call('GET', f'/contents/{path}?ref=main')
    if current and not isinstance(current, list) and base64.b64decode(current['content']) == content:
        continue
    op = {'operation': 'update' if current else 'create', 'path': path, 'content': base64.b64encode(content).decode()}
    if current:
        op['sha'] = current['sha']
    files.append(op)
for path in a.delete:
    current = call('GET', f'/contents/{path}?ref=main')
    if current and not isinstance(current, list):
        files.append({'operation': 'delete', 'path': path, 'sha': current['sha']})
if not files:
    print('nothing to change')
    sys.exit(0)
call('POST', '/contents', {'branch': 'main', 'message': a.message, 'files': files})
print(f'{len(files)} files committed to {a.repo} (signed by Gitea)')
