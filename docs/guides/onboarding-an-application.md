# Onboarding an application

For application teams and the platform engineers who review their requests. Onboarding gives an
application its own namespace on the hub and on every cluster it may run on. Deploying components
into it comes next (plan week 7).

## 1. What a team asks for

| You decide | Example | Rules |
|---|---|---|
| Application name | `checkout` | Lower-case letters, digits, dashes; at most 59 characters. Becomes the hub namespace `app-checkout` and the namespace `checkout` on clusters |
| Owning team | `payments` | Your team, as in its cluster set `team-payments` |
| Owner groups | `sg-payments-dev` | Identity-provider (Entra ID) groups whose members may change the application on the hub |
| Cluster sets | `team-payments`, `shared-te` | Your team's clusters (`team-<team>`) and shared clusters (`shared-<env>`) |
| Application type | `standard` | How the namespace is set up on each cluster (below) |

Ask through **Backstage → Create → "Onboard application"**: the form checks every field and opens a
pull request to the `fleet` repository with `np/applications/<name>.yaml`. Without Backstage, open the same
pull request yourself:

```yaml
apiVersion: ssp.io/v1alpha1
kind: Application
metadata:
  name: checkout
spec:
  owner:
    team: payments
    groups: [sg-payments-dev]
  type: standard
  clusterSets: [team-payments, shared-te]
```

## 2. What the platform engineer checks and merges

A platform engineer approves every request (KEP open question 10). Check that:

- the team owns the cluster sets it lists (`team-<its team>`), and shared sets are ones the team
  may use;
- the owner groups exist and belong to that team;
- the name is not taken by another team's application.

Merge the pull request. Flux applies `fleet/np/applications/` within a minute.

## 3. What appears

| Where | What | Check with |
|---|---|---|
| Hub | Namespace `app-checkout`, labelled with the application and team | `kubectl get application checkout` (Ready) |
| Hub | RoleBinding `ssp-application-team`: the owner groups may write components, workloads and release bindings in `app-checkout` only | `kubectl auth can-i create components.ssp.io -n app-checkout --as x --as-group sg-payments-dev` |
| Hub | A `ManagedClusterSetBinding` per cluster set (only SSP may create these) | `kubectl -n app-checkout get managedclustersetbindings` |
| Each cluster of those sets | Namespace `checkout` (Pod Security: enforce baseline, warn restricted), ServiceAccount `ssp-app-checkout` that every deployment runs as, its Role, a ResourceQuota, a LimitRange and a default-deny NetworkPolicy (same-namespace traffic allowed) | `kubectl get application checkout -o jsonpath='{.status.clusters}'` |

Backstage shows it under **Applications** (owner, namespaces, clusters, link to the file) and in the
catalog as a System owned by the team; **Requests** shows the pull request until it is merged, then
the application's status.

If the application stays not Ready, its conditions say why: a cluster set that does not exist
(`ClusterSetsBound`), an unknown application type, or clusters still applying the namespace
(`NamespacesRendered`).

## Changing and removing

- **More or fewer cluster sets:** change `clusterSets` in a pull request. SSP adds or removes the
  set bindings and the namespace on the clusters that join or leave.
- **Removing:** delete `applications/<name>.yaml` in a pull request. SSP waits until the
  application has no release bindings left (its status says which), then removes the namespace
  from every cluster, the set bindings and the hub namespace.
