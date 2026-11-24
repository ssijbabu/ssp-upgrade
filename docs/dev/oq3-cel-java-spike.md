# OQ 3 spike: OpenChoreo's template syntax on `cel-java`

Plan week 5, day 21. Question (KEP open question 3): is `cel-java` (`dev.cel:cel`) enough for
OpenChoreo's template syntax, extension functions and cost limits?

**Recommendation: yes, use `cel-java` 0.15.0.** Every construct OpenChoreo's templates use
evaluates; the gaps are in cost accounting and are closed in SSP's engine code.

## What OpenChoreo's engine does (`internal/template`)

- Walks the template tree; strings with `${...}` are expressions. A string that is exactly one
  expression keeps the result's type (`${spec.replicas}` → `3`); otherwise results are
  interpolated as text (objects as JSON). Map keys may be expressions. Expressions are found by
  brace counting that skips quoted strings; nested `${` is an error.
- `oc_omit()` returns a sentinel; a field or list item whose value is the sentinel is dropped.
- CEL environment: optional types (`.?x.orValue(d)`), extensions `strings`, `encoders`, `math`,
  `lists` (range capped), `sets`, two-variable comprehensions (`transformList`, `transformMap`,
  `transformMapEntry`), and SSP-relevant custom functions `oc_omit`, `oc_merge` (variadic, by
  macro), `oc_generate_name`, `oc_dns_label`, `oc_generate_name_limit`, `oc_hash`.
- Cost: cel-go's static estimate per expression, actual cost per evaluation, a per-reconcile
  budget shared by every render, and cancellation by context deadline.

## Results on `cel-java` 0.15.0

| Construct | Result |
|---|---|
| `size(workload.endpoints) > 0`, `has(...) ? ... : oc_omit()` | Works (standard macros must be enabled explicitly) |
| `workload.endpoints.transformList(name, ep, {...})`, `transformMap(name, ep, filter, ep)` | Works (`CelExtensions.comprehensions()`) |
| `ep.?basePath.orValue("/")` | Works (`enableOptionalSyntax` and `CelExtensions.optional()`) |
| `oc_merge(a, b)` as a custom function | Works; variadic form needs a macro (`CelMacro.newGlobalVarArgMacro`) |
| `strings`, `math`, `lists`, `sets`, `encoders` | Available as `CelExtensions.*` |
| Runaway loop (`10 × 10 × 12` nested `map`) | Stopped: "Iteration budget exceeded: 1000" (`comprehensionMaxIterations`) |
| Per-evaluation cost | Not reported by cel-java. An evaluation listener (`Program.trace`) is called for every evaluated node; counting nodes gives a cost, and throwing from the listener stops evaluation |

## Gaps and how SSP closes them

1. **No actual-cost API.** SSP counts evaluated nodes per expression and per reconcile (budget),
   plus `comprehensionMaxIterations`, plus a wall-clock render timeout. Units differ from cel-go's,
   so limits are SSP's own numbers, not OpenChoreo's.
2. **No static cost estimator** like cel-go's `EstimateCost`. SSP relies on the runtime limits
   instead of refusing expensive templates up front.
3. **Map iteration order** follows the Java map. SSP converts inputs to sorted maps so renders,
   and error messages, are stable between reconciles.
4. **Custom functions are re-implemented in Java** (`oc_omit`, `oc_merge`, `oc_generate_name`,
   `oc_dns_label`, `oc_hash`); OpenChoreo's test cases for them are ported as fixtures.

Templates written for OpenChoreo port by changing the API group, unless they use functions SSP
has not implemented; the engine reports an undeclared function by name.
