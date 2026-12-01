# From first commit to production: a walkthrough

For application teams new to SSP (plan week 15). Each step links to the guide with the details.

1. **Onboard the application** ([onboarding](onboarding-an-application.md)). A pull request to
   the `fleet` repository adds `np/applications/<app>.yaml`. A platform engineer approves it. Your namespace
   `app-<app>` and the namespaces on your clusters appear within minutes.
2. **Describe your component** ([authoring components](authoring-components.md)):
   - `kubectl ssp scaffold component` writes the `Component` and `Workload`
   - `kubectl ssp render` shows what will run
3. **Build from source** ([builds](builds.md)). Add `spec.build` and push. SSP builds and signs
   the image on the build cluster, and makes a release.
4. **Run in dv.** Add `deploy/bindings/dv/<component>.yaml` (follows the latest release).
   `kubectl ssp status <component> --app <app>` shows it per cluster.
5. **Promote to te** ([promotion](promotion.md)). `kubectl ssp promote <component> --app <app>`
   opens a pull request that pins the release healthy in dv. `te` refuses releases that are not.
6. **Export to production** ([production releases](production-releases.md)).
   `kubectl ssp release export <release> --app <app> --repo <releases-pr checkout>` opens the
   production pull request with its evidence. An Operator approves; production rebuilds your commit
   and runs it in the next change window.
7. **Watch it.** Backstage → SSP → Production, or `kubectl ssp history <component> --app <app>`.
   Roll back with a revert pull request.

Credentials: none. Your workloads have SPIFFE identities ([secrets](secrets.md)), builds sign without
keys, and every change is a pull request.
