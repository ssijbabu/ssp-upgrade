# Contributing to SSP

## Ground rules

- **Java 25, Quarkus, Java Operator SDK** for everything in this repository ([KEP constraint C-2](../CAPI/enhancements/0001-self-service-platform-on-ocm/README.md#constraints)). The Backstage plugins in `backstage/` are TypeScript, as Backstage requires.
- **No changes to OCM** (constraint C-1). SSP uses OCM only through its Kubernetes APIs.
- **Everything a team or platform engineer changes goes through Git.** Controllers read Git's state from the hub; they never write to Git.
- **No stored secrets** (SR-5). Do not add Secrets, tokens or long-lived certificates to manifests. Local development credentials live in `.local/`, which is not committed.

## Workflow

1. Branch from `main`.
2. Make the change with tests. Controllers keep their logic in plain classes (for example `StatusCalculator`, `ClusterRequestRules`) so most tests need no cluster.
3. Run `./mvnw verify`. It runs the unit tests and checks formatting (google-java-format through Spotless; fix with `./mvnw spotless:apply`).
4. If you changed an API type, run `hack/update-crds.sh` and commit `config/crd/`.
5. If the change affects behaviour on a cluster, run the end-to-end tests: `hack/kind-up.sh`, then `./mvnw -Pe2e verify -pl e2e -am`.
6. Open a pull request. One approval from a code owner is required.

## Running the controller from your IDE

```bash
hack/kind-up.sh --no-ssp        # hub without the in-cluster controller
cd controllers && ../mvnw quarkus:dev
```

Dev mode applies the CRDs and watches the current kube context. The admission webhook is not called in this mode (the API server cannot reach your machine), so requests are only checked by the reconciler.

## Definition of done

Merged with tests; documented if users can see it; shown in the end-to-end suite if it changes what happens on a cluster.
