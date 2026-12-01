# Production releases

For application teams and Operators. How a release goes from `te` to production (plan week 12).

## As a developer

1. Run the release in `te` until it is healthy (`kubectl ssp promote <component> --app <app>`).
2. Export it, from a checkout of `releases-pr`, with your own Git login:

   ```
   kubectl ssp release export checkout-api-7f9c2e1a3b --app checkout --repo ~/src/releases-pr
   ```

   This opens a pull request with the release, the `pr` binding and the evidence: source commit,
   build, the image `te` ran, and its health per cluster. To change production settings, edit
   `apps/<app>/bindings/<component>-pr.yaml` in the same pull request (overrides, as in `te`).
3. Wait for an Operator. After the merge, production rebuilds your commit on its own build
   cluster and runs that image in the next change window. Backstage → SSP → Production shows
   where it is (waiting for a window, rebuilding, rolling out).

Nothing else changes production: not `kubectl`, not the portal.

## As an Operator

Review the pull request in `releases-pr`. It tells you:

- **What:** the component, the release and its source commit.
- **Evidence:** how long it ran healthy in `te`, and on which clusters.
- **Build:** the template and path production will rebuild.

Approve it to let it in. The merge is signed by the Git host; `pr-hub` applies nothing else.

- **Change windows** are in `fleet/pr/environments/pr.yaml` (`changeWindows`, with days, start, end and time zone).
- **Rollback:** a revert pull request, approved the same way.

See the [Operator runbook](../runbooks/operator.md).
