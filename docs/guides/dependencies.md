# Dependencies

For application teams. Call another component by name; SSP tells you where it is (plan week 19).

```yaml
# In the caller's Workload
dependencies:
  - {component: orders, endpoint: api}                       # same application
  - {application: payments, component: ledger, endpoint: grpc, envName: LEDGER_ADDR}
```

| Field | Meaning |
|---|---|
| `component`, `endpoint` | The component you call and which of its endpoints |
| `application` | The other application; leave it out for your own |
| `envName` | The environment variable that receives the address. The default is `<COMPONENT>_<ENDPOINT>_URL` |

In each environment, SSP finds where the component runs and writes its address into your
container's environment. It uses the narrowest visibility that works:

- **Within your application:** `project`, then `namespace`, `internal` or `external`.
- **Another application:** `internal`, then `namespace` or `external`.

A dependency can be in one of three states:

| State | Meaning |
|---|---|
| Resolved | The address is in your environment variable |
| Pending | The target does not run in this environment yet; your component runs without the variable until it does |
| Refused | The target's endpoint does not list your application in `allowedCallers`, or is not visible outside its application. Your binding is not Ready |

```
kubectl ssp deps <component> --app <application>
```

Backstage shows the same on the component page.

## Allowing callers

The owner of an endpoint decides who may call it from other applications:

```yaml
endpoints:
  grpc: {type: GRPC, port: 9000, visibility: [internal], allowedCallers: [checkout, shop]}
```

The network policy for `namespace` visibility then lets only those applications' namespaces in.
