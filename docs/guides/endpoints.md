# Endpoints

For application teams. How callers reach your component (plan weeks 17 and 18).

Declare endpoints on the Workload. Each has a protocol and one or more visibilities:

```yaml
endpoints:
  api:     {type: HTTP, port: 8080, visibility: [project, external], basePath: /api}
  admin:   {type: HTTP, port: 9090}                  # no visibility: project
  orders:  {type: GRPC, port: 9000, visibility: [internal]}
  feed:    {type: TCP,  port: 7000, visibility: [internal]}
```

| Visibility | Who can call it | Address |
|---|---|---|
| `project` | Your application's own components | `http://<component>.<application>.svc.cluster.local:<port>` |
| `namespace` | Other SSP applications on the same cluster | same |
| `internal` | Every cluster of the environment, through its internal gateway | `http://<application>-<component>.<env>.internal.ssp.local` |
| `external` | Outside callers, through the environment's external gateway | `https://<application>-<component>.<env>.ssp.local` |

Anything not allowed is blocked by network policy. The binding shows the resolved addresses:

```
kubectl ssp endpoints <component> --app <application>
```

Backstage shows them on the component page, per environment.

## Protocols

| Type | Gateway route | Notes |
|---|---|---|
| `HTTP`, `GraphQL`, `Websocket` | HTTPRoute, matched on `basePath` | |
| `GRPC` | GRPCRoute | |
| `TCP`, `UDP` | TCPRoute, UDPRoute | Use the gateway's `tcp` and `udp` listeners; the address carries the port |

TLS passthrough uses `TCP`.

## For platform engineers

Each protocol is a `ClusterEndpointType`, in `platform/endpoint-types`. It defines, per
visibility, the objects to render and the address template. Releases freeze the endpoint types
they use, like component types.

Every cluster runs the `ssp-gateway` add-on: the Gateway API CRDs, kgateway, and the gateways
`ssp-gateway` (external) and `ssp-internal-gateway`. Regenerate it with `hack/update-gateway.sh`.
Routes may attach only from SSP application namespaces.
