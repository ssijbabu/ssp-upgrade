# ADR-012: Module manager

- **Status:** Accepted (upgrade plan week 1)
- **Context:** `ssp-upgrade/plan/architecture/03-module-manager.md`

## Decision

1. A core controller reconciles `Module` objects that Flux applies from `modules/*.yaml` in the
   platform repository. Nothing installs modules by hand.
2. Steps, each idempotent and owned by the `Module`: resolve (pull by digest, verify signature
   against `ModuleTrust`, check dependencies, validate config), definition, control plane
   (`OCIRepository` + `HelmRelease` in `ssp-module-<name>`), extensions, add-ons (field-managed
   `ClusterType.spec.addOns`), platform kinds, observability, experience, status.
3. Removal refuses while the module is in use (`uninstall.blockWhile`, its kinds, sections,
   gates); CRDs in `uninstall.keep` stay.
4. Upgrades may run a migration Job; rollbacks only within `rollbackTo`; `upgrade.strategy:
   Manual` waits for `ssp.io/approve-upgrade: <version>`.
5. pr accepts only versions attested `ssp.io/verified-on-np`.
