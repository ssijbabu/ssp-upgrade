# Alerts

For application teams and SREs (plan week 23). Teams write the rules; SREs own the channels.
Nobody handles a credential.

## Writing rules (teams)

Add the `alert-rules` trait to the component:

```yaml
traits:
  - name: alert-rules
    parameters:
      rules:
        - name: HighMemory
          expr: sum(k8s_pod_memory_working_set_bytes{ssp_application="checkout",ssp_component="checkout-api"}) > 4e8
          for: 10m
          severity: warning
          summary: checkout-api uses more than 400 MB
```

The rules travel with the release. SSP evaluates them on the stack's observability backend, not
on your clusters, and labels each alert with `ssp_application`, `ssp_component` and
`ssp_environment`.

## Where alerts go (SREs)

The stack's Alertmanager routes every SSP alert to the SRE channel. Where the environment turns
incidents on, SSP also opens an incident: a Warning event `Incident` on the binding, visible with
`kubectl describe releasebinding` and in Backstage.

| Environment setting (`spec.alerting`) | Default | Effect |
|---|---|---|
| `rules` | true | Evaluate the teams' rules in this environment |
| `incidents` | false | Open incidents from firing alerts |

Channels are platform configuration. A real stack reads the channels' webhook addresses from
Key Vault with Alertmanager's workload identity. Locally the "SRE channel" is a webhook that logs
what it receives (`kubectl -n ssp-observe logs deploy/sre-channel`).
