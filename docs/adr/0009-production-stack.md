# ADR-009: The production stack and its only entry

- **Status:** Accepted (plan week 12). Assumes KEP open question 5 (production rebuild) is "rebuild".
- **Context:** KEP "Promotion to production", "Production Approval"; SR-3, SR-9

## Decision

1. **A second, isolated stack.** `pr-hub` runs its own OCM hub, Cluster API, Flux, SPIRE
   (`pr.ssp.internal`), registry and SSP. It shares nothing with `np-hub` but the Git host.
2. **One way in: `releases-pr`.** `kubectl ssp release export` (as the developer, with their Git
   login) writes the frozen `ComponentRelease` (marked `ssp.io/exported-from`, export schema `1`),
   the `pr` `ReleaseBinding` and the evidence (commit, build, image, health in `te`) to a branch,
   and opens a pull request. It refuses a release that is not Ready in `te` or has no recorded
   commit and build, and writes only schemas the target lists in `schema.yaml`.
3. **Three controls for SR-9.** The Git host requires an Operator's approval (code owners,
   approvals from team `operators`); `pr-hub`'s Flux applies `releases-pr` only at commits signed
   by the Git host's merge key (`GitRepository.spec.verify`); `pr-hub` admits application kinds
   only from its Flux tenants, and `ComponentRelease`s only when exported in a known schema
   (`ValidatingAdmissionPolicy ssp-production-flux-only`).
4. **Production rebuilds.** An `Environment` with `rebuild: true` binds a release only after a
   `BuildRun` of its recorded commit (and the recorded `build`) succeeded on this stack's build
   cluster; the binding runs that image. The binding reports whether the digest equals the one
   non-production built (`status.rebuild.reproducible`), a check, not a gate.
5. **Change windows** (`Environment.spec.changeWindows`): outside every window a binding keeps
   what it runs and shows the new release as `pendingRelease`, reason `OutsideChangeWindow`.
6. **Releases record how they were built** (`ComponentRelease.spec.build`), outside the release
   name's hash, so existing releases keep their names.

## Consequences

- A release reaches production in its next window after approval plus one build.
- Rollback is a revert pull request with the same approval.
- Locally both hubs read the np hub's Gitea through its node; the stacks share no other route,
  trust or credential (`docs/dev/production-stack.md` has the isolation review).
