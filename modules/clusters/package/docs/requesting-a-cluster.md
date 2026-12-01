# Requesting a cluster

For application teams. A cluster is a file in the `fleet` repository, in your stack's folder (`np/clusters/`); you ask for one with a pull request.

## With kubectl ssp

```bash
git clone <fleet URL> fleet
kubectl ssp cluster create --type local-small --team payments --env dv --repo fleet
```

The command checks your request against the cluster type on the current hub, writes `clusters/payments-dv.yaml` on a new branch, pushes it with your Git login and opens a pull request. Add `--dry-run` to see the file without changing anything.

| Option | Default | Meaning |
|---|---|---|
| `--type` | (required) | Cluster type, for example `local-small`. `kubectl get clustertypes` lists them. |
| `--team` | (required) | Your team. |
| `--env` | (required) | `dv` or `te` in non-production. |
| `--size` | `small` | A size the type defines. |
| `--version` | newest the type allows | Kubernetes version. |
| `--name` | `<team>-<env>` | Add a suffix if you need a second cluster: `payments-dv-2`. |

## By hand

```yaml
apiVersion: ssp.io/v1alpha1
kind: KubernetesCluster
metadata:
  name: payments-dv
spec:
  type: local-small
  team: payments
  environment: dv
  size: small
  version: v1.36.1
```

## After the merge

```bash
kubectl ssp cluster get payments-dv
```

| Phase | Meaning |
|---|---|
| `Pending` | Accepted; Cluster API objects are being created |
| `Provisioning` | Nodes are starting |
| `Registering` | Nodes are ready; the cluster is joining OCM, or waiting for its add-ons |
| `Ready` | Registered with OCM and the type's add-ons are healthy |
| `Failed` | The request cannot proceed; the message says why |

A local cluster takes a few minutes. You cannot apply the file with `kubectl` yourself: requests come from Git only.

To scale, upgrade or delete the cluster later, see [Cluster lifecycle](cluster-lifecycle.md).
