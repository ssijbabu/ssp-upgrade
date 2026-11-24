# SSP: Self-Service Platform on OCM

SSP is an internal developer platform with OpenChoreo's capabilities, built on [Open Cluster Management](https://open-cluster-management.io) (OCM). The design is in the enhancement [SSP-0001](../CAPI/enhancements/0001-self-service-platform-on-ocm/README.md); the work follows the [implementation plan](../CAPI/Plan/Implementation-Plan.md).

**Status: plan weeks 1 to 3.** Cluster provisioning works for local clusters: a `KubernetesCluster` request in Git becomes a Cluster API cluster, joins OCM in its team's cluster set, gets the platform add-ons and becomes `Ready`. Changing the file scales or upgrades it; removing it deletes the cluster. The application platform starts in week 4.

**Progress, pending work and how to resume:** see [STATUS.md](STATUS.md).

## Core and modules

SSP is a small **core** and **modules** (ADR-010 to ADR-014, and `ssp-upgrade/plan`). Core takes an
application from Git to its environments on OCM-managed clusters and runs the module manager; every
other capability (clusters, builds, supply chain, observability, alerts, networking, progressive
delivery, resources, identity, the production stack, the portal) is a module: one signed OCI
artifact that brings its kinds, controller, add-ons, platform kinds, portal views, forms and CLI
commands, enabled by a `Module` object in the platform repository.

| Path | Contents |
|---|---|
| [`core/`](core/) | Core: controllers, admission, conversion webhook, render-hook pipeline, module manager |
| [`sdk/`](sdk/) | `ssp-module-sdk`: what modules build on |
| [`sdk-ui/`](sdk-ui/) | `@ssp/module-ui`: what coded portal bundles build on |
| [`modules/`](modules/) | First-party modules; each has `package/` (module.yaml, chart, views, forms, commands) |
| [`charts/`](charts/) | `ssp-core` and the `ssp-module-lib` library chart |
| [`tools/`](tools/) | `ssp-module` (init, verify, package, push, sign), conformance, v1beta2 migration |
| [`hack/cutover/`](hack/cutover/) | Moving a running hub to the module layout, and back |

## What is here (before the module layout)

| Path | Contents |
|---|---|
| [`api/`](api/) | Java types for the `ssp.io/v1alpha1` resources: `ClusterType`, `KubernetesCluster`. CRDs are generated from them. |
| [`controllers/`](controllers/) | The cluster controller (Quarkus, Java Operator SDK), the providers, and the admission webhook |
| [`cli/`](cli/) | `kubectl ssp`: `version`, `context`, `cluster list`, `get`, `create`, `scale`, `upgrade` |
| [`e2e/`](e2e/) | End-to-end tests against the local hub |
| [`backstage/`](backstage/) | Backstage plugins (TypeScript): clusters list and cluster page |
| [`hack/`](hack/) | Scripts for the local hub |
| [`fixtures/`](fixtures/) | Local copies of the `platform` and `fleet-np` repositories, loaded into Gitea |
| [`config/`](config/) | Webhook manifests and the generated CRDs |
| [`docs/`](docs/) | Concepts, guides, ADRs and developer notes |

## Quick start

Needs Docker (with about 8 GB of memory for the hub and two local clusters), Java 25, kind, kubectl, flux and git. `hack/tools.sh` downloads the pinned `clusterctl` and `clusteradm` into `bin/`.

```bash
hack/kind-up.sh                 # local hub: OCM, Cluster API (Docker provider), Gitea, Flux, SSP
./mvnw -q -pl cli -am package -DskipTests
alias kubectl-ssp='java -jar cli/target/ssp-cli-0.1.0-SNAPSHOT-runner.jar'

# Request a cluster the way a team does: a pull request to fleet-np
git clone http://localhost:3000/ssp/fleet-np.git /tmp/fleet-np
source .local/gitea.env && export GITEA_TOKEN=$GITEA_DEVELOPER_TOKEN
kubectl-ssp cluster create --type local-small --team payments --env dv --repo /tmp/fleet-np
# Approve and merge the pull request in Gitea as ssp-admin, then:
kubectl-ssp cluster list
kubectl-ssp cluster get payments-dv

hack/kind-down.sh               # delete everything
```

A cluster takes a few minutes to become `Ready`: nodes ready, joined to OCM, platform add-ons running.

`hack/dev-clusters.sh` requests the development clusters later weeks use: `payments-dv`, `payments-te` and `shared-te`.

## Build and test

```bash
./mvnw verify                          # build, unit tests, formatting check
./mvnw spotless:apply                  # fix formatting
./mvnw -Pe2e verify -pl e2e -am        # end-to-end tests against the local hub
```

See [docs/dev/local-environment.md](docs/dev/local-environment.md) for how the local hub fits together, and [CONTRIBUTING.md](CONTRIBUTING.md) for how to work on SSP.
