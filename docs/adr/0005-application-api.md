# ADR-005: Application API

- **Status:** Accepted (plan week 4; the plan calls it ADR-004, which was already taken)
- **Context:** KEP SSP-0001, API; OpenChoreo's `openchoreo.dev/v1alpha1` kinds

## Decision

1. **Kinds and scope.** Cluster-scoped, written by platform engineers through Git: `Application`,
   `ApplicationType`, `Environment`, `PromotionPath`, `ClusterComponentType`, `ClusterTrait`.
   Namespaced in `app-<application>`: `Component`, `Workload`, `ComponentRelease`,
   `ReleaseBinding`. Later weeks add `ClusterEndpointType`, `Endpoint`, `ClusterResourceType`,
   `Resource`, `BuildTemplate` and `BuildRun`.
2. **OpenChoreo's names and shapes where they exist.** `ClusterComponentType` and `ClusterTrait`
   keep OpenChoreo's fields (`workloadType`, `parameters`/`environmentConfigs` as
   `openAPIV3Schema`, `validations`, `resources` with `id`/`includeWhen`/`forEach`/`var`/
   `template`, trait `creates` and `patches`) and its `${...}` expression syntax, so OpenChoreo
   types can be ported by changing the API group. Renames: `Project` → `Application`,
   `ClusterProjectType` → `ApplicationType`, `DeploymentPipeline` → `PromotionPath`.
3. **SSP-specific fields.** `Application.spec.clusterSets` (OCM sets the application may use);
   `Application.spec.owner.groups` (identity-provider groups); `Environment.spec.stack`
   (`np`/`pr`) and `production`; `ReleaseBinding.spec.rollout` (OCM rollout strategy);
   `Component.spec.autoRelease`.
4. **`PromotionPath` is one source and its targets** (`dv → [te]`), not a whole pipeline: each
   allowed move is its own object, written in `fleet-np` or `fleet-pr`.
5. **A `ComponentRelease` is frozen.** It copies the component type's and each trait's spec at
   release time, so a later type change never changes a running release. The API server enforces
   `self == oldSelf` on the spec.
6. **Validation in the API server where it is cheap**, as CEL rules generated from Java
   annotations: unique resource ids, the workload resource present, unique trait instance names,
   production only in `pr`, no promotion to itself, immutable fields. Checks over lists of plain
   strings (pattern of each cluster set, duplicates) exceed the CEL cost budget and are done by
   the controllers instead.
7. **Java types use public fields** (no getters and setters), unlike the week 1 cluster kinds.
   Jackson and the CRD generator treat them the same; the classes stay readable.

## Consequences

- OpenChoreo samples port with small edits (see `fixtures/platform/component-types/web-service.yaml`).
- The template engine (plan week 5) must support OpenChoreo's syntax and the functions the
  fixtures use (`oc_omit`, `oc_merge`, `oc_generate_name`, `transformList`, `transformMap`).
- `ApiValidationIT` keeps the CEL rules honest: ten invalid examples must be refused with their
  messages.
