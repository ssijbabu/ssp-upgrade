# Writing a module

A module brings one capability to SSP on every plane it needs (ADR-010 to ADR-014): API kinds and a
controller on the hub, add-ons on clusters, platform kinds, portal views and forms, CLI commands,
alert rules, permissions and docs. It is one signed OCI artifact; the module manager installs it
when the platform repository lists it.

## 1. Start from the template

```bash
tools/ssp-module/ssp-module init mything --dir ~/src
```

This gives a Quarkus service on the SDK (`io.ssp:ssp-module-sdk`), `package/module.yaml`, a chart on
`ssp-module-lib`, a view, a conformance file and CI. `ssp-module-autoscaling` is a complete example
built outside this repository.

## 2. Plug into core only through the contracts (ADR-013)

| You need | Use |
|---|---|
| Developers to configure your module on a component, workload or binding | An extension section (`planes.control.extensions.sections`, with a schema) |
| Platform engineers to configure it per environment | A policy kind with `spec.targetRef` (`io.ssp.sdk.Policies`) |
| To hold a binding until something is done | A readiness gate (`planes.control.readinessGates`) and a condition in your PreRender answer |
| To change what is delivered | A render hook (`RenderHookServer`): Freeze, PreRender or PostRender. Declare the kinds you may remove or replace |
| To report on a core object | `status.extensions.<module>` (`io.ssp.sdk.StatusExtensions`; bindings: in your hook answer) |
| To validate | `ValidatingAdmissionPolicy` objects in your chart |
| The portal to refresh when your objects change | `planes.control.notices` |
| An API for the portal and CLI | JAX-RS resources; `io.ssp.sdk.ModuleApiFilter` checks the caller, `io.ssp.sdk.Access` asks the hub what they may do |
| A caller without a user (a webhook inside the hub) | `ssp.module.unauthenticated-paths`, exact paths; limit who reaches them with `network.allowFrom` |
| Application repositories to declare your kinds | `rbac.applicationRules` in your chart's values (aggregated into Flux's `ssp-flux-application`) |
| Teams to use your kinds in their namespaces | `rbac.teamRules` (aggregated into `ssp-application-team`) |

Never patch fields core owns and never depend on core's classes: only `ssp-api` and the SDK.

## 3. Portal and CLI

* Views are YAML (`portal.ssp.io/v1 View`) for a slot: `component.tab@v1`, `component.overview.card@v1`,
  `environment.card.fact@v1`, `application.section@v1`, `home.card@v1`, `page@v1`, ... Blocks:
  facts, table, status, logs, chart, graph, actions, callout, markdown, section, columns, tabs, detail.
* A coded bundle (`experience.bundle`) only when data cannot express it; the platform team must allow
  code for your module (`Module.spec.allowCode`). Use `@ssp/module-ui`.
* Forms are Scaffolder templates using `ssp:git:pull-request` (a repository role, `fleet`,
  `platform` or `releases`, or an application; it works on every Git host, ADR-015).
* To change files in Git from your module's code, use `io.ssp.sdk.git.Git`: it finds the
  repository's Git host and calls its provider module. Never call a Git host's API yourself.
* CLI commands are `cli/commands.yaml`; users run them with `kubectl ssp run <command>`.

## 4. Package, sign, check, publish

```bash
ssp-module verify package
ssp-module package package --build
ssp-module push package oci://<registry>/ssp-modules/mything      # prints the digest
ssp-module sign <registry>/ssp-modules/mything@<digest> --key cosign.key
tools/conformance/conformance.py static package
tools/conformance/conformance.py live package --context <test hub>
```

Your chart bundles `ssp-module-lib` when you package it. A new lib chart version (its network
policy, RBAC or security defaults) reaches your module only when you package and publish again.

## 5. Enable it

A pull request to the platform repository adding `modules/mything.yaml` (a `Module` with the OCI
source and exact version), and, once, your registry and key in the hub's `ModuleTrust`. On the
production hub, only versions that ran on np for a day (`ssp.io/verified-on-np`) are accepted.

### Keyless signing

Modules signed keylessly in CI (`cosign sign` with an OIDC token, Fulcio certificate, Rekor entry)
are trusted by identity instead of a key. The hub then needs the Fulcio roots and the Rekor public
key in Secrets, because it verifies everything offline: the Rekor bundle's signed entry timestamp,
that the log entry is this signature over this manifest, the certificate chain at the time the
entry was logged, and the signer's subject and issuer.

```yaml
- registry: oci://ghcr.io/acme/ssp-modules/
  identity:
    subject: https://github.com/acme/mything/.github/workflows/release.yaml@refs/heads/main
    issuer: https://token.actions.githubusercontent.com
    roots: {name: sigstore-trust, namespace: ssp-system, key: fulcio.pem}
    rekor: {name: sigstore-trust, namespace: ssp-system, key: rekor.pub}
```

`cosign` must upload the bundle with the signature (the default with a transparency log); a keyless
signature without one is refused.
