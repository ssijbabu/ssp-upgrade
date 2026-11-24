#!/usr/bin/env bash
# Observability backends on the local hub (plan week 22): OpenTelemetry gateway, Prometheus, Loki.
source "$(dirname "$0")/lib.sh"
need kubectl
sed -e "s|@OTEL_COLLECTOR_VERSION@|${OTEL_COLLECTOR_VERSION}|g" -e "s|@PROMETHEUS_VERSION@|${PROMETHEUS_VERSION}|g" \
    -e "s|@LOKI_VERSION@|${LOKI_VERSION}|g" -e "s|@ALERTMANAGER_VERSION@|${ALERTMANAGER_VERSION}|g" -e "s|@HTTP_ECHO_VERSION@|${HTTP_ECHO_VERSION}|g" -e "s|@OTLP_NODE_PORT@|${OTLP_NODE_PORT}|g" \
    "$ROOT/hack/manifests/observe.yaml" | hub apply -f - >/dev/null
for d in gateway prometheus loki alertmanager sre-channel; do hub -n ssp-observe rollout status "deploy/$d" --timeout=300s >/dev/null; done
log "Observability backends ready in ssp-observe (OTLP at ${HUB_HOST}:${OTLP_NODE_PORT})"
# Where this stack's clusters send telemetry (ssp-telemetry add-on variables).
hub create namespace ssp-addons --dry-run=client -o yaml | hub apply -f - >/dev/null
hub apply -f - >/dev/null <<YAML
apiVersion: addon.open-cluster-management.io/v1alpha1
kind: AddOnDeploymentConfig
metadata: {name: ssp-telemetry, namespace: ssp-addons}
spec:
  agentInstallNamespace: ssp-telemetry
  customizedVariables:
    - {name: HUB_HOST, value: "${HUB_HOST}"}
    - {name: OTLP_PORT, value: "${OTLP_NODE_PORT}"}
YAML
