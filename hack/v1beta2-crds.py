#!/usr/bin/env python3
"""Gives the generated core CRDs their served versions for the move to v1beta2
(ssp-upgrade/plan/migration/api-changes.md).

The Java types generate v1beta2. The CRDs of the baseline (v1alpha1 and v1beta1, same schema, module
fields in core kinds) are kept as served, not stored versions, and the API server converts between
them through core's conversion webhook (/convert on ssp-core). Kinds that moved to a module's group
are not touched here: their modules own their CRDs.

    hack/v1beta2-crds.py <generated-crd.yml>... --legacy <dir with the baseline CRDs> --out <dir>
    [--namespace ssp-system] [--storage v1beta1|v1beta2]

--storage v1beta1 (the default) keeps objects stored as before until the cut-over switches it
(migration/cutover.md step 5).
"""
import argparse
import copy
import os
import sys

import yaml

CORE = {
    'applications', 'applicationtypes', 'components', 'workloads', 'componentreleases', 'releasebindings',
    'environments', 'promotionpaths', 'clustercomponenttypes', 'clustertraits',
}


def carry_new_fields(old_schema, new_schema):
    """The legacy versions also accept what only v1beta2 has (extension sections, readiness gates):
    v1beta1 is the stored version until the cut-over, so a v1beta2 write must fit in it, and the
    API server ignores metadata on status writes, so status sections cannot go to an annotation."""
    old_props = old_schema.get('properties', {})
    new_props = new_schema.get('properties', {})
    for part in ('spec', 'status'):
        o, n = old_props.get(part), new_props.get(part)
        if not o or not n:
            continue
        for name, sub in n.get('properties', {}).items():
            if name not in o.setdefault('properties', {}):
                o['properties'][name] = copy.deepcopy(sub)
        # A release's frozen workload carries the workload's sections too.
        ow, nw = o.get('properties', {}).get('workload'), n.get('properties', {}).get('workload')
        if ow and nw:
            for name, sub in nw.get('properties', {}).items():
                if name not in ow.setdefault('properties', {}):
                    ow['properties'][name] = copy.deepcopy(sub)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('crds', nargs='+')
    ap.add_argument('--legacy', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--namespace', default='ssp-system')
    ap.add_argument('--storage', default='v1beta1', choices=['v1beta1', 'v1beta2'])
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    for path in a.crds:
        crd = yaml.safe_load(open(path))
        plural = crd['spec']['names']['plural']
        if crd['spec']['group'] == 'ssp.io' and plural in CORE:
            legacy_path = os.path.join(a.legacy, f'{plural}.ssp.io-v1.yml')
            if os.path.exists(legacy_path):
                legacy = yaml.safe_load(open(legacy_path))
                old = legacy['spec']['versions'][0]
                carry_new_fields(old['schema']['openAPIV3Schema'], crd['spec']['versions'][0]['schema']['openAPIV3Schema'])
                versions = []
                for name in ('v1alpha1', 'v1beta1'):
                    v = copy.deepcopy(old)
                    v['name'] = name
                    v['served'] = True
                    v['storage'] = name == a.storage
                    if name == 'v1alpha1':
                        v['deprecated'] = True
                        v['deprecationWarning'] = 'ssp.io/v1alpha1 is deprecated; use ssp.io/v1beta2'
                    versions.append(v)
                new = crd['spec']['versions'][0]
                new['name'] = 'v1beta2'
                new['served'] = True
                new['storage'] = a.storage == 'v1beta2'
                crd['spec']['versions'] = versions + [new]
                crd['spec']['conversion'] = {
                    'strategy': 'Webhook',
                    'webhook': {
                        'conversionReviewVersions': ['v1'],
                        'clientConfig': {'service': {'name': 'ssp-core', 'namespace': a.namespace, 'path': '/convert', 'port': 443}},
                    },
                }
                crd.setdefault('metadata', {}).setdefault('annotations', {})['cert-manager.io/inject-ca-from'] = f'{a.namespace}/ssp-webhook'
        out = os.path.join(a.out, os.path.basename(path))
        with open(out, 'w') as f:
            yaml.safe_dump(crd, f, sort_keys=False)
        print(f'wrote {out}')


if __name__ == '__main__':
    sys.exit(main())
