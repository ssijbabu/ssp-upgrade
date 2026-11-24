# ADR-011: Module package

- **Status:** Accepted (upgrade plan week 1)
- **Context:** `ssp-upgrade/plan/architecture/02-module-package.md`

## Decision

1. A module is one OCI artifact: `module.yaml` (a `ModuleDefinition`), a Helm chart, and folders
   `addons/`, `platform/`, `portal/`, `cli/`, `observability/`, `docs/`, `tests/`.
2. Layers by media type: `application/vnd.ssp.module.manifest.v1+yaml` for `module.yaml`,
   `application/vnd.cncf.helm.chart.content.v1.tar+gzip` for the chart, and
   `application/vnd.ssp.module.folder.v1.tar+gzip` (annotation `io.ssp.folder`) per folder.
3. Artifacts are signed with cosign; the signature and an SBOM are attached.
4. Semver per module; `requires.core` and `requires.modules` are semver ranges; optional
   dependencies are checked only when present.
5. `tools/ssp-module` packages (`package`), publishes (`push`), verifies (`verify`) and scaffolds
   (`init`) modules. Every module chart uses the `ssp-module-lib` library chart.
