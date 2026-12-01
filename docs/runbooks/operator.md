# Operator runbook

For Operators of the production stack.

## Approving a release

1. Open the pull request in `releases-pr` (Backstage → SSP → Production lists them).
2. Check the evidence:
   - the source commit, and that it is what the team means to ship
   - health in `te`: Ready on every cluster, for long enough
   - the build template and path
3. Approve, then merge. The Git host signs the merge commit; `pr-hub` applies only signed commits.
4. Watch it in Backstage → Production:
   - `OutsideChangeWindow`: it rolls out when the window opens
   - `WaitingForRebuild`: `pr-build` is building the commit
   - `Ready`
5. A rebuild that failed shows `RebuildFailed` with the reason. Ask the team, then revert or
   re-export.

## Change windows

Edit `fleet/pr/environments/pr.yaml`, `spec.changeWindows`, in a pull request. Each window has
`days` (empty means every day), `start`, `end` (HH:MM; an `end` before `start` runs past midnight)
and `timeZone`. Bindings merged outside a window keep their current release and show the new one
as pending.

## Rollback

Revert the release's pull request in `releases-pr`. The revert needs the same approval. The
previous release is unchanged in Git, so production goes back to a known state; it is rebuilt from
its commit again unless the build is still there.

## Break-glass

Nobody, Operators included, can write production's application objects on `pr-hub`
(`ssp-production-flux-only`). In an emergency, a platform engineer with cluster-admin removes the
policy binding, makes the change, puts it back, and files the incident. Pushing to `releases-pr`
around the pull request does nothing: the commit is not signed by the Git host's key.

## Modules (core and modules, ADR-010 to ADR-014)

| Task | How |
|---|---|
| See what runs | `kubectl get modules` (phase per module), `kubectl ssp module get <name>` (state per plane, what uses it); the portal's Platform page, Modules section |
| Enable a module | A pull request adding `modules/<name>.yaml` (exact version) to the production platform repository; the version must carry `ssp.io/verified-on-np` |
| Upgrade | A pull request changing `spec.source.version`. With `upgrade.strategy: Manual`, approve it with the annotation `ssp.io/approve-upgrade: <version>` (another pull request) |
| Roll back | A pull request back to the earlier version; refused when the running version's `rollbackTo` does not cover it (`Resolved=False, RollbackRefused`) |
| Remove | `enabled: false`; the module manager refuses while something uses it (`InUse` condition lists what) |
| A module is Failed | `kubectl get module <name> -o yaml`: `Resolved` (pull, signature, dependencies, settings), `ControlPlaneReady` (its HelmRelease in `ssp-module-<name>`), `AddOnsReady` |
| Bindings wait for a module | `kubectl get releasebinding -o yaml`: `GatesReady` names the gate and the module; `Degraded` when a gate got no answer in its timeout |
