# ADR-010: Core and modules

- **Status:** Accepted (upgrade plan week 1)
- **Context:** `ssp-upgrade/plan/architecture/01-core-and-modules.md`

## Decision

1. **The line.** A capability is core only if an application cannot get from Git to a running
   workload in an environment without it. Everything else is a module.
2. **Core** is: `Application`, `ApplicationType`, `Component`, `Workload` (container and endpoint
   declarations), `ComponentRelease`, `ReleaseBinding`, `Environment`, `PromotionPath`,
   `ClusterComponentType`, `ClusterTrait`; the template engine; delivery through OCM; promotion and
   override rules; the module manager; the portal shell; the CLI's core commands.
3. **Endpoint declarations stay in core.** Component types render container ports and Services from
   `workload.endpoints` (`web-service` does), so the declaration is core. Their exposure (endpoint
   types, gateways, visibilities, addresses), dependencies and resource `uses` are modules.
4. **Modules:** clusters (+ providers local, aks, vks), build, supply-chain, observability,
   alerts, networking, progressive-delivery, resources (+ types), identity, production-stack,
   portal, dev-environment; autoscaling is built out of tree.
5. **Planes are places,** not products: control (hub), data, build, observability, experience. A
   module declares what it brings to each.
6. **Code layout:** `core/` (was `controllers/`), `sdk/`, `modules/<name>/`, `charts/`,
   `tools/`. The core artifact must not depend on any module artifact (enforced by ArchUnit).
