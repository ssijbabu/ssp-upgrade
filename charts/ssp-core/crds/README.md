Core CRDs: copied from `core/target/kubernetes/*.ssp.io-v1.yml` and given their served versions
(v1alpha1, v1beta1 with the old schema; v1beta2 stored) and the conversion webhook by
`hack/v1beta2-crds.py`, which `tools/ssp-module/ssp-module core-chart` runs.
