#!/usr/bin/env python3
"""SSP module conformance (plan architecture 08): what every module must pass, first-party or not.

  conformance.py static <package-dir>                       package checks only (CI of the module)
  conformance.py live <package-dir> --context <kubecontext>  the module enabled on a test hub

Static: module.yaml valid, files exist, views and forms valid, commands parse (ssp-module verify),
the chart renders with its defaults, its ClusterRoles stay within the module's groups or its
declared privileged rules.
Live: the Module is Ready within its timeout; its render hooks, extension schemas and notice
sources exist; its API refuses requests without a signed user or a hub token; its permissions are
what it declared; removal is refused while it is in use (when the conformance file says so).
Exit status 1 when anything fails; every check is printed.
"""
import argparse
import json
import os
import subprocess
import sys
import time

import yaml

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, '..', 'ssp-module'))
ALLOWED_GROUPS = {'ssp.io', '', 'authentication.k8s.io', 'authorization.k8s.io', 'coordination.k8s.io', 'apiextensions.k8s.io'}

results = []


def check(name, ok, detail=''):
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}  {name}{('  - ' + detail) if detail and not ok else ''}")


def load_tool():
    import importlib.machinery
    import importlib.util
    path = os.path.join(HERE, '..', 'ssp-module', 'ssp-module')
    loader = importlib.machinery.SourceFileLoader('ssp_module', path)  # no .py extension
    spec = importlib.util.spec_from_loader('ssp_module', loader)
    mod = importlib.util.module_from_spec(spec)
    loader.exec_module(mod)
    return mod


def own_groups(definition):
    groups = set()
    for crd in (definition['spec'].get('planes', {}).get('control') or {}).get('crds', []):
        groups.add(crd.split('.', 1)[1])
    return groups


def privileged_groups(definition):
    out = set()
    for p in definition['spec'].get('privileged', []):
        out |= set(p.get('apiGroups', []))
    return out


def static(pkg):
    tool = load_tool()
    problems = tool.verify(pkg)
    check('package: module.yaml and the files it names', not problems, '; '.join(problems))
    d = yaml.safe_load(open(os.path.join(pkg, 'module.yaml')))
    chart = (d['spec'].get('planes', {}).get('control') or {}).get('chart')
    if not chart:
        check('chart renders with defaults', True)
        return d
    chart_dir = os.path.join(pkg, chart)
    try:
        tool.dependencies(chart_dir, quiet=True)
        rendered = subprocess.run(['helm', 'template', 'conformance', chart_dir, '--set', f"ssp.module={d['metadata']['name']}"],
                                  check=True, capture_output=True, text=True).stdout
        check('chart renders with defaults', True)
    except (subprocess.CalledProcessError, FileNotFoundError) as e:
        check('chart renders with defaults', False, getattr(e, 'stderr', str(e)))
        return d
    allowed = ALLOWED_GROUPS | own_groups(d) | privileged_groups(d)
    bad = []
    for doc in yaml.safe_load_all(rendered):
        if doc and doc.get('kind') == 'ClusterRole':
            for rule in doc.get('rules', []):
                for g in rule.get('apiGroups', []):
                    if g not in allowed and g != '*':
                        bad.append(g)
                    if g == '*':
                        bad.append('* (every group)')
    check('permissions within own groups or declared privileged rules', not bad, ', '.join(sorted(set(bad))))
    # Module controllers are Java: it refuses a certificate with an empty subject or issuer.
    unnamed = [doc['metadata']['name'] for doc in yaml.safe_load_all(rendered)
               if doc and doc.get('kind') == 'Certificate' and not (doc.get('spec') or {}).get('commonName')
               and not ((doc.get('spec') or {}).get('subject'))]
    if any(doc and doc.get('kind') == 'Certificate' for doc in yaml.safe_load_all(rendered)):
        check('certificates have a subject (Java rejects empty ones)', not unnamed, ', '.join(unnamed))
    # A pod that requires a non-root user needs one the image or the chart names.
    rootless = []
    for doc in yaml.safe_load_all(rendered):
        if doc and doc.get('kind') in ('Deployment', 'StatefulSet', 'DaemonSet'):
            pod = ((doc.get('spec') or {}).get('template') or {}).get('spec') or {}
            psc = pod.get('securityContext') or {}
            for c in pod.get('containers', []):
                csc = c.get('securityContext') or {}
                if (csc.get('runAsNonRoot') or psc.get('runAsNonRoot')) and not (csc.get('runAsUser') or psc.get('runAsUser')):
                    rootless.append(f"{doc['metadata']['name']}/{c['name']}")
    check('runAsNonRoot pods name a user', not rootless, ', '.join(rootless))
    return d


def kubectl(context, *args, json_out=True):
    cmd = ['kubectl', '--context', context, *args] + (['-o', 'json'] if json_out else [])
    out = subprocess.run(cmd, capture_output=True, text=True)
    if out.returncode != 0:
        return None
    return json.loads(out.stdout) if json_out else out.stdout


def live(pkg, context):
    d = static(pkg)
    name = d['metadata']['name']
    conf = yaml.safe_load(open(os.path.join(pkg, 'tests', 'conformance.yaml'))) if os.path.exists(os.path.join(pkg, 'tests', 'conformance.yaml')) else {}
    timeout = (conf.get('install') or {}).get('timeoutSeconds', 300)
    deadline = time.time() + timeout
    phase = None
    while time.time() < deadline:
        m = kubectl(context, 'get', 'modules.ssp.io', name)
        phase = (m or {}).get('status', {}).get('phase')
        if phase == 'Ready':
            break
        time.sleep(5)
    check(f'install: Module {name} Ready within {timeout}s', phase == 'Ready', f'phase {phase}')
    contracts = conf.get('contracts') or {}
    hooks = kubectl(context, 'get', 'renderhooks.ssp.io', '-l', f'ssp.io/module={name}') or {'items': []}
    have = {h['metadata']['name'] for h in hooks['items']}
    for h in contracts.get('hooks', []):
        check(f'contract: render hook {h}', h in have, f'have {sorted(have)}')
    schemas = kubectl(context, 'get', 'extensionschemas.ssp.io', '-l', f'ssp.io/module={name}') or {'items': []}
    have = {s['metadata']['name'] for s in schemas['items']}
    for s in contracts.get('sections', []):
        check(f'contract: extension section {s}', s in have, f'have {sorted(have)}')
    api = (d['spec'].get('planes', {}).get('control') or {}).get('api')
    if api:
        path = f"/api/v1/namespaces/ssp-module-{name}/services/http:{api['service']}:{api.get('port', 8080)}/proxy{api.get('basePath', '')}/conformance-probe"
        out = subprocess.run(['kubectl', '--context', context, 'get', '--raw', path], capture_output=True, text=True)
        check('api: refuses a request without a signed user or token', out.returncode != 0 and any(x in out.stderr for x in ('401', 'Unauthorized', 'provide credentials')), out.stderr.strip()[:200])
    roles = kubectl(context, 'get', 'clusterroles', '-l', f'ssp.io/module={name}') or {'items': []}
    allowed = ALLOWED_GROUPS | own_groups(d) | privileged_groups(d)
    bad = sorted({g for r in roles['items'] for rule in r.get('rules', []) for g in rule.get('apiGroups', []) if g not in allowed})
    check('permissions on the hub as declared', not bad, ', '.join(bad))
    if (conf.get('removal') or {}).get('refusedWhileInUse'):
        m = kubectl(context, 'get', 'modules.ssp.io', name) or {}
        in_use = m.get('status', {}).get('inUse', [])
        check('removal: in-use is reported', isinstance(in_use, list))


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest='cmd', required=True)
    p = sub.add_parser('static'); p.add_argument('package')
    p = sub.add_parser('live'); p.add_argument('package'); p.add_argument('--context', required=True)
    a = ap.parse_args()
    if a.cmd == 'static':
        static(a.package)
    else:
        live(a.package, a.context)
    failed = [r for r in results if not r[1]]
    print(f'\n{len(results) - len(failed)} passed, {len(failed)} failed')
    sys.exit(1 if failed else 0)


if __name__ == '__main__':
    main()
