# Managed resources

For application teams. Ask for a database (or another service the platform offers) the same way
you ask for everything else: a file in your repository (plan week 20).

```yaml
# deploy/resources/orders-db-dv.yaml: one Resource per environment
apiVersion: ssp.io/v1alpha1
kind: Resource
metadata: {name: orders-db-dv}
spec:
  type: postgres
  environment: dv
  parameters: {database: orders}
  deletionPolicy: Retain        # keep the data if this file is removed (default: Delete)
```

Use it from a workload:

```yaml
uses:
  - {resource: orders-db, envPrefix: DB_}   # matches orders-db or orders-db-<environment>
```

Until the resource is ready in the binding's environment, the binding waits (`WaitingForResources`).
Then the container gets the outputs as `DB_HOST`, `DB_PORT`, `DB_DATABASE` and `DB_USER`. The same
outputs are in the ConfigMap `orders-db-outputs` on each cluster.

```
kubectl ssp resources --app <application>
```

## Without passwords

Outputs never contain a password.

- **On Azure:** Postgres accepts only Entra sign-in. Your workload signs in with its workload
  identity, and the platform grants that identity a database role.
- **Locally:** the database trusts connections from your namespace.
- **Services that only take a password:** use the Key Vault fallback ([secrets](secrets.md)).

## Available types

| Type | Local | Azure |
|---|---|---|
| `postgres` | StatefulSet on each cluster of the environment | Azure Database for PostgreSQL flexible server (Azure Service Operator) |

Platform engineers add types as `ClusterResourceType`s in `platform/resource-types`. Each type
defines:

- its parameters
- the objects to deliver
- `readyWhen` rules, read through status feedback
- the outputs
