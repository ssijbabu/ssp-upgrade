#!/usr/bin/env bash
# Regenerates fixtures/platform/addons/ssp-gateway.yaml (plan week 17): the Gateway API CRDs
# (experimental channel, for TCP and UDP routes) and kgateway, plus two Gateways per cluster in
# ssp-gateway: ssp-gateway (external) and ssp-internal-gateway (internal; on a real stack an
# internal load balancer). Routes may attach from SSP application namespaces only. CRD schemas are
# dropped, as for Argo: the full ones are over what OCM delivers in one ManifestWork.
source "$(dirname "$0")/../../../hack/lib.sh"
need curl python3 helm
out="$ROOT/modules/networking/package/addons/ssp-gateway.yaml"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
curl -fsSL -o "$tmp/gateway-api.yaml" \
  "https://github.com/kubernetes-sigs/gateway-api/releases/download/${GATEWAY_API_VERSION}/experimental-install.yaml"
helm template kgateway-crds oci://cr.kgateway.dev/kgateway-dev/charts/kgateway-crds \
  --version "${KGATEWAY_VERSION#v}" --namespace kgateway-system > "$tmp/kgateway-crds.yaml"
helm template kgateway oci://cr.kgateway.dev/kgateway-dev/charts/kgateway \
  --version "${KGATEWAY_VERSION#v}" --namespace kgateway-system > "$tmp/kgateway.yaml"
python3 - "$tmp" "$out" "$KGATEWAY_VERSION" <<'PY'
import sys, yaml
tmp, out, version = sys.argv[1:]
def load(p):
    return [d for d in yaml.safe_load_all(open(p)) if d]
manifests = [{"apiVersion": "v1", "kind": "Namespace", "metadata": {"name": "kgateway-system"}},
             {"apiVersion": "v1", "kind": "Namespace", "metadata": {"name": "ssp-gateway"}}]
for d in load(f"{tmp}/gateway-api.yaml") + load(f"{tmp}/kgateway-crds.yaml"):
    if d["kind"] == "CustomResourceDefinition":
        for v in d["spec"]["versions"]:
            v["schema"] = {"openAPIV3Schema": {"type": "object", "x-kubernetes-preserve-unknown-fields": True}}
            v.pop("additionalPrinterColumns", None)
        # Keep api-approved.kubernetes.io: Kubernetes requires it on *.k8s.io groups.
        ann = d["metadata"].get("annotations") or {}
        d["metadata"]["annotations"] = {k: v for k, v in ann.items() if k == "api-approved.kubernetes.io"}
        if not d["metadata"]["annotations"]:
            d["metadata"].pop("annotations")
        d.pop("status", None)
    if d["kind"] in ("Namespace",) and d["metadata"]["name"] in ("kgateway-system",):
        continue
    # Gateway API's own upgrade guard (a ValidatingAdmissionPolicy) is for clusters where people
    # install CRDs by hand; here the add-on owns them.
    if d["kind"] in ("ValidatingAdmissionPolicy", "ValidatingAdmissionPolicyBinding"):
        continue
    manifests.append(d)
for d in load(f"{tmp}/kgateway.yaml"):
    if d["kind"] == "Job" or d["kind"] == "Pod":
        continue
    manifests.append(d)
def gateway(name, http_port):
    allowed = {"namespaces": {"from": "Selector", "selector": {"matchLabels": {"app.kubernetes.io/managed-by": "ssp"}}}}
    return {"apiVersion": "gateway.networking.k8s.io/v1", "kind": "Gateway",
            "metadata": {"name": name, "namespace": "ssp-gateway"},
            "spec": {"gatewayClassName": "kgateway",
                     "listeners": [
                         {"name": "http", "protocol": "HTTP", "port": http_port, "allowedRoutes": allowed},
                         {"name": "tcp", "protocol": "TCP", "port": http_port + 1000, "allowedRoutes": {**allowed, "kinds": [{"kind": "TCPRoute"}]}},
                         {"name": "udp", "protocol": "UDP", "port": http_port + 2000, "allowedRoutes": {**allowed, "kinds": [{"kind": "UDPRoute"}]}}]}}
manifests += [gateway("ssp-gateway", 8080), gateway("ssp-internal-gateway", 8081)]
# The work agent applies Gateway API objects and kgateway's kinds (Kubernetes' "admin" has neither).
manifests.append({"apiVersion": "rbac.authorization.k8s.io/v1", "kind": "ClusterRole",
                  "metadata": {"name": "ssp:work-agent:gateway",
                               "labels": {"open-cluster-management.io/aggregate-to-work": "true"}},
                  "rules": [{"apiGroups": ["gateway.networking.k8s.io", "gateway.kgateway.dev"],
                             "resources": ["*"], "verbs": ["get", "list", "watch", "create", "update", "patch", "delete"]}]})
addon = {"apiVersion": "addon.open-cluster-management.io/v1alpha1", "kind": "AddOnTemplate",
         "metadata": {"name": "ssp-gateway-" + version.lstrip("v")},
         "spec": {"addonName": "ssp-gateway", "agentSpec": {"workload": {"manifests": manifests}}}}
cma = {"apiVersion": "addon.open-cluster-management.io/v1alpha1", "kind": "ClusterManagementAddOn",
       "metadata": {"name": "ssp-gateway"},
       "spec": {"addOnMeta": {"displayName": "Gateways (endpoints)", "description": "Gateway API, kgateway, and the external and internal gateways."},
                "supportedConfigs": [{"group": "addon.open-cluster-management.io", "resource": "addontemplates",
                                      "defaultConfig": {"name": "ssp-gateway-" + version.lstrip("v")}}],
                "installStrategy": {"type": "Placements", "placements": [{"name": "ssp-managed-clusters", "namespace": "ssp-addons"}]}}}
with open(out, "w") as f:
    f.write("# Generated by hack/update-gateway.sh from Gateway API and kgateway %s; do not edit.\n" % version)
    yaml.safe_dump_all([addon, cma], f, sort_keys=False, width=1000)
PY
log "$(wc -c < "$out") bytes written to ${out#$ROOT/}"
