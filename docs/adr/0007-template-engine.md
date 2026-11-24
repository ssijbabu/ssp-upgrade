# ADR-007: Template engine on `cel-java`

- **Status:** Accepted (plan week 5; the plan calls it ADR-006). Decides KEP open question 3.
- **Context:** [OQ 3 spike](../dev/oq3-cel-java-spike.md); OpenChoreo `internal/template`

## Decision

1. **SSP renders templates with `cel-java` (`dev.cel:cel` 0.15.0)** in a plain Java module,
   `template`, used by the controllers and `kubectl ssp render`.
2. **OpenChoreo's syntax and semantics:** `${...}` found by brace counting; a lone expression keeps
   its type, mixed text is interpolated; map keys may be expressions; `oc_omit()` removes a field
   or list item (also inside computed maps); `includeWhen`, `forEach` (lists, or maps as
   `{key, value}` in key order) with `var`; extensions optional types, strings, encoders, math,
   lists, sets and two-variable comprehensions; `oc_merge` (variadic), `oc_generate_name`,
   `oc_dns_label`, `oc_generate_name_limit`, `oc_hash`. Generated names are byte-for-byte
   OpenChoreo's (SHA-256 suffix, per-part truncation), so names do not change between platforms.
   OpenChoreo's `TestEngineRender` cases (36) run as SSP tests.
3. **Limits, in SSP's own units** (cel-java has no cost API): evaluated CEL nodes, at most 100 000
   per expression and 1 000 000 per render (one `Budget` per reconcile); at most 10 000 iterations
   per comprehension; a 5 s render deadline. Breaches are `TemplateException`s with stable
   messages (no amounts spent), so status conditions do not flap.
4. **Rendering order for a component:** type validations; type resources; then each trait
   (embedded first, then the component's, which must be in `allowedTraits`): parameter schema
   defaults and validation, trait validations, `creates`, then `patches` (RFC 6902 `add`, `remove`,
   `replace`; target by group, version, kind and optional `where`) over everything rendered before.
5. **Parameter schemas** get Kubernetes-style defaults (a nested default applies once its parent
   exists) and validation of the subset types use (type, required, enum, ranges, lengths, pattern,
   items, `additionalProperties`, local `$ref`); unknown fields are errors.
6. **Template variables:** `metadata` (name, namespace, componentName, applicationName,
   environmentName, labels, podSelectors, executor), `parameters`, `environmentConfigs`,
   `workload`, `gateway`, and `trait` in traits; patches also see `resource`.

## Consequences

- OpenChoreo templates port by changing the API group, unless they use OpenChoreo-only context
  (for example `dataplane`, `configurations`, `dependencies.toContainerEnvs()`); later plan weeks
  add what SSP needs.
- No static cost estimate: an expensive template fails at render time with a clear message, not at
  admission.
- `protobuf-java` is pinned to 4.36.2 in the parent pom (cel-java needs it; Quarkus's BOM has 4.35).
