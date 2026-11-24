#!/usr/bin/env python3
"""Adds ssp.io/v1beta1 to every generated SSP CRD (plan week 25).

v1beta1 has the same schema as v1alpha1, so the API server converts between them without a
webhook (conversion strategy None): objects are stored as v1beta1, both versions are served, and
v1alpha1 answers with a deprecation warning. A later version that changes the schema adds a
conversion webhook here.

    hack/beta-crds.py <crd.yml>...     (rewrites the files in place)
"""
import copy
import sys

import yaml

for path in sys.argv[1:]:
    docs = [d for d in yaml.safe_load_all(open(path)) if d]
    for crd in docs:
        if crd.get("kind") != "CustomResourceDefinition" or not crd["spec"]["group"] == "ssp.io":
            continue
        versions = crd["spec"]["versions"]
        alpha = next(v for v in versions if v["name"] == "v1alpha1")
        beta = next((v for v in versions if v["name"] == "v1beta1"), None)
        if beta is None:
            beta = copy.deepcopy(alpha)
            beta["name"] = "v1beta1"
            versions.append(beta)
        else:
            schema = copy.deepcopy(alpha)
            schema["name"] = "v1beta1"
            versions[versions.index(beta)] = beta = schema
        alpha["storage"] = False
        alpha["served"] = True
        alpha["deprecated"] = True
        alpha["deprecationWarning"] = "ssp.io/v1alpha1 is deprecated; use ssp.io/v1beta1 (same fields)"
        beta["storage"] = True
        beta["served"] = True
        beta.pop("deprecated", None)
        beta.pop("deprecationWarning", None)
        crd["spec"]["conversion"] = {"strategy": "None"}
    with open(path, "w") as f:
        yaml.safe_dump_all(docs, f, sort_keys=False)
