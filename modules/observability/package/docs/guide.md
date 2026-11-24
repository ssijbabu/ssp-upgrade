# Observability

For application teams and SREs. Logs and metrics by component, across every cluster (plan week
22).

```
kubectl ssp logs checkout-api --app checkout --env dv --since 30m
kubectl ssp metrics checkout-api --app checkout
```

You see the applications you may read on the hub, and no others: SSP's observer API checks your
token and asks the hub's RBAC. With a certificate-only kubeconfig (the local kind admin), pass
`--as-service-account <namespace>/<name>`. You need the right to create tokens for that service
account.

## What is collected

The `ssp-telemetry` add-on runs an OpenTelemetry collector on every node. It collects from pods
in SSP application namespaces only:

- **Logs:** the pods' container output.
- **Metrics:** CPU and memory per pod, from the kubelet.

Every record is labelled:

| Label | From |
|---|---|
| `ssp.application`, `ssp.team` | The namespace |
| `ssp.component`, `ssp.environment` | The pod |
| `ssp.cluster` | The cluster |

Platform namespaces are not collected.

## Where it goes

| | Local | Real stack |
|---|---|---|
| Backends | The hub's `ssp-observe` namespace: an OpenTelemetry gateway, Prometheus and Loki, each kept 7 days | The stack's observability cluster (`np-observe`, `pr-observe`): Prometheus and OpenSearch |
| Transport | OTLP over HTTP to the hub's port 30431 | mTLS with the collector's SVID |
| Production | `pr-hub` has its own backends; nothing crosses between the stacks | Same |

## Fleet health

The hub itself exports the `ssp_*` gauges (clusters, add-ons, bindings); see the
[SRE runbook](../runbooks/sre.md).
