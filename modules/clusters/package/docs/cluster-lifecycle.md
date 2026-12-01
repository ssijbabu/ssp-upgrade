# Cluster lifecycle

For application teams and platform engineers. Every change is a pull request to the file that defines the cluster; SSP applies it when it is merged. In production (`fleet/pr/`) every change needs an Operator's or a platform engineer's approval.

## Scale

```bash
kubectl ssp cluster scale payments-dv --size medium --repo fleet
```

Changes `spec.size` to another size the cluster's type defines. Cluster API adds or removes workers (and control plane nodes, if the size changes them). The cluster stays `Ready`; `kubectl ssp cluster get` shows the node counts.

## Upgrade

```bash
kubectl ssp cluster upgrade payments-dv --version v1.36.4 --repo fleet
```

Changes `spec.version` to a newer version the type allows. Versions cannot go down. Cluster API replaces the control plane nodes first, then the workers. While it rolls, the cluster stays `Ready` and the message reads, for example, `Ready; rolling to v1.36.4 (2/4 nodes up to date)`. `status.kubernetesVersion` changes once every node runs the new version.

## Delete

Remove `clusters/<name>.yaml` in a pull request. When it is merged:

1. The admission webhook refuses the deletion while applications are placed on the cluster (from week 6). Move them first; the pull request merges, but Flux reports the refusal until they are gone.
2. SSP removes the cluster from OCM while it still runs, so OCM's agent can remove the add-ons and work it installed.
3. SSP deletes the Cluster API cluster, which removes its machines.
4. SSP deletes the namespace and the request disappears.

If the cluster is broken and cannot leave OCM within five minutes, SSP deletes the machines anyway and then cleans up what OCM left behind.

Nothing is left behind: no containers or machines, Cluster API objects, kubeconfig Secret, OCM objects or namespace. The cluster's set stays, because other clusters may use it.

## What cannot change

`type`, `team`, `environment` and `stack` are fixed when the cluster is created. To change them, request a new cluster and delete the old one.
