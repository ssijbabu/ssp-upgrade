# ADR-013: Extension contracts

- **Status:** Accepted (upgrade plan week 1)
- **Context:** `ssp-upgrade/plan/architecture/04-extension-contracts.md`

## Decision

Modules plug into core only through these contracts:

1. **Extension sections** `spec.extensions.<module>` on core kinds, validated against
   `ExtensionSchema` objects; refused when the module is not enabled; copied into releases.
2. **Policy attachment:** module resources with `targetRef` to a core object
   (`EnvironmentGateway`, `AlertingPolicy`, `RebuildPolicy`).
3. **Readiness gates:** `ReleaseBinding.spec.readinessGates`; `Ready` waits for each gate's
   condition; a gate unknown past its timeout makes the binding `Degraded`.
4. **Status contributions** under `status.extensions.<module>` and conditions prefixed with the
   module's group, enforced by admission on the status subresource.
5. **Admission policies** (`ValidatingAdmissionPolicy`) shipped by modules.
6. **Render hooks** (`RenderHook`): `PreRender` may wait, fail, add environment variables, replace
   the image, rename, or pass render inputs; `PostRender` may add objects, remove or replace
   objects of the kinds it declares, and report status. Core caches by input digest and labels
   what each hook produced (`ssp.io/rendered-by`).
7. **Cluster provider API** (a contract of the clusters module).
8. **Notice sources** (`NoticeSource`) for the portal's change stream.
9. **Module APIs** behind the portal's proxy, with signed user headers.
10. **Incident events** with `ssp.io/module` and `ssp.io/severity` annotations.
