# Secrets

For application teams. How your component gets credentials without a Kubernetes Secret.

SSP application namespaces hold no Secrets, and the platform checks it on every end-to-end run.
Use these, in this order.

## 1. No secret at all: your workload's identity

Every pod has a SPIFFE identity, `spiffe://<trust domain>/ns/<namespace>/sa/<service account>`.
Mount the Workload API and use a SPIFFE library (go-spiffe, java-spiffe, py-spiffe) or a sidecar:

```yaml
volumes:
  - name: spiffe
    csi: {driver: csi.spiffe.io, readOnly: true}
containers:
  - name: app
    env:
      - {name: SPIFFE_ENDPOINT_SOCKET, value: unix:///spiffe-workload-api/spire-agent.sock}
    volumeMounts:
      - {name: spiffe, mountPath: /spiffe-workload-api, readOnly: true}
```

- **Service to service:** mutual TLS with X.509-SVIDs. Authorise by SPIFFE ID, not by network.
- **Azure services:** exchange a JWT-SVID for an Entra token (workload identity federation), then
  use Key Vault, Storage, SQL and others with no password. *Available once the stack's SPIRE issuer
  is registered in Entra (not on the local stack yet).*

The identity is renewed automatically (X.509 every hour). Your code must re-read it, which the
libraries do.

## 2. A value you cannot avoid: Key Vault, mounted as a file

For third-party API keys and other values that have no federation, keep them in your team's Key
Vault and mount them with the Secrets Store CSI driver (as a file, never synced to a Kubernetes
Secret). *Coming with the AKS work; not on the local stack yet.*

## What not to do

- Do not create Secrets in your namespaces, or use a trait that renders one: the platform's checks
  report every Secret in an application namespace.
- Do not put credentials in `env` overrides or `files` overrides: they are stored in Git.
