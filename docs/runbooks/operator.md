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

Edit `fleet-pr/environments/pr.yaml`, `spec.changeWindows`, in a pull request. Each window has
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
