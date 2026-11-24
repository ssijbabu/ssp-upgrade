#!/usr/bin/env python3
"""Rewrites the SSP files of a repository checkout to ssp.io/v1beta2 (migration/api-changes.md):
module fields of core kinds move into spec.extensions.<module>, and Environment fields that became
policy objects are written as those objects next to the Environment.

    tools/migrate/v1beta2.py <checkout> [--dry-run]

Run it on an application repository, the platform repository and the fleet repositories, and open
a pull request with the result. The hub converts v1beta1 files on apply anyway; this keeps the
files in one format so that examples, forms and diffs match what the hub stores.
"""
import argparse
import copy
import os
import re
import sys

import yaml

MOVES = {
    'Component': {'spec': [('build', 'build', None)]},
    'Workload': {'spec': [('dependencies', 'networking', 'dependencies'), ('uses', 'resources', 'uses')]},
    'ReleaseBinding': {'spec': [('traffic', 'progressive-delivery', 'traffic'), ('line', 'production-stack', 'line'),
                                ('adopt', 'production-stack', 'adopt')]},
}
GROUP_MOVES = {
    'KubernetesCluster': 'clusters.ssp.io/v1beta2', 'ClusterType': 'clusters.ssp.io/v1beta2',
    'BuildTemplate': 'build.ssp.io/v1beta2', 'BuildRun': 'build.ssp.io/v1beta2',
    'ClusterEndpointType': 'networking.ssp.io/v1beta2',
    'Resource': 'resources.ssp.io/v1beta2', 'ClusterResourceType': 'resources.ssp.io/v1beta2',
}
# The module framework kinds have their own version (ssp.io/v1alpha1) and do not move.
FRAMEWORK = {'Module', 'ModuleDefinition', 'ModuleTrust', 'ExtensionSchema', 'RenderHook', 'NoticeSource'}
POLICIES = {
    'gateway': ('networking.ssp.io/v1', 'EnvironmentGateway'),
    'internalGateway': ('networking.ssp.io/v1', 'EnvironmentGateway'),
    'alerting': ('alerts.ssp.io/v1', 'AlertingPolicy'),
    'rebuild': ('supplychain.ssp.io/v1', 'RebuildPolicy'),
}


def migrate(doc):
    """The doc in v1beta2, and extra documents (policies) to write beside it."""
    extra = []
    if not isinstance(doc, dict) or not str(doc.get('apiVersion', '')).startswith('ssp.io/'):
        return doc, extra
    kind = doc.get('kind')
    if kind in FRAMEWORK:
        return doc, extra
    if kind in GROUP_MOVES:
        doc['apiVersion'] = GROUP_MOVES[kind]
        return doc, extra
    if str(doc.get('apiVersion')) == 'ssp.io/v1beta2':
        return doc, extra
    doc['apiVersion'] = 'ssp.io/v1beta2'
    spec = doc.get('spec') or {}
    for field, module, to in MOVES.get(kind, {}).get('spec', []):
        if field in spec:
            value = spec.pop(field)
            ext = spec.setdefault('extensions', {})
            if to is None:
                ext[module] = value
            else:
                ext.setdefault(module, {})[to] = value
    if kind == 'Environment':
        name = doc['metadata']['name']
        by_kind = {}
        for field, (api, pkind) in POLICIES.items():
            if field not in spec:
                continue
            value = spec.pop(field)
            p = by_kind.setdefault(pkind, {'apiVersion': api, 'kind': pkind, 'metadata': {'name': name},
                                           'spec': {'targetRef': {'kind': 'Environment', 'name': name}}})
            if pkind == 'AlertingPolicy':
                p['spec'].update(value or {})
            elif pkind == 'RebuildPolicy':
                if not value:
                    by_kind.pop(pkind)
            else:
                p['spec'][field] = value
        extra = list(by_kind.values())
    return doc, extra


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('checkout')
    ap.add_argument('--dry-run', action='store_true')
    a = ap.parse_args()
    changed = 0
    for root, _, files in os.walk(a.checkout):
        if '/.git' in root:
            continue
        for f in files:
            if not f.endswith(('.yaml', '.yml')):
                continue
            path = os.path.join(root, f)
            try:
                docs = list(yaml.safe_load_all(open(path)))
            except yaml.YAMLError:
                continue
            before = yaml.safe_dump_all(docs, sort_keys=False)
            out, extras = [], []
            for d in copy.deepcopy(docs):
                m, extra = migrate(d)
                out.append(m)
                extras += extra
            text = yaml.safe_dump_all(out + extras, sort_keys=False)
            # Only files whose content changes are written. When only apiVersion changes, the
            # line is edited in place so comments stay; otherwise the file is rewritten.
            def without_version(ds):
                return [{k: v for k, v in d.items() if k != 'apiVersion'} if isinstance(d, dict) else d for d in ds]
            if not extras and without_version(out) == without_version(docs) and out != docs:
                raw = open(path).read()
                for old, new in zip(docs, out):
                    if isinstance(old, dict) and old.get('apiVersion') != new.get('apiVersion'):
                        raw = re.sub(r'(?m)^apiVersion:\s*' + re.escape(str(old['apiVersion'])) + r'\s*$',
                                     'apiVersion: ' + new['apiVersion'], raw, count=1)
                changed += 1
                print(('would update ' if a.dry_run else 'updated ') + os.path.relpath(path, a.checkout))
                if not a.dry_run:
                    with open(path, 'w') as fh:
                        fh.write(raw)
                continue
            if out + extras != docs:
                changed += 1
                print(('would rewrite ' if a.dry_run else 'rewrote ') + os.path.relpath(path, a.checkout))
                if not a.dry_run:
                    with open(path, 'w') as fh:
                        fh.write(text)
    print(f'{changed} file(s)')


if __name__ == '__main__':
    sys.exit(main())
