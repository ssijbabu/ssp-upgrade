# ADR-014: Portal and CLI extensions

- **Status:** Accepted (upgrade plan week 1)
- **Context:** `ssp-upgrade/plan/architecture/05-portal-extensions.md`, `06-cli-extensions.md`

## Decision

1. The portal shell offers versioned **slots** (`component.tab@v1`, ...). Modules fill them with
   **declarative views** (`portal.ssp.io/v1 View`): blocks (facts, table, status, logs, chart,
   graph, actions, callout, markdown, tabs, section, columns, detail), `{field}` interpolation, CEL
   in `when`/`while` evaluated by the backend.
2. **Coded bundles** (module federation) only for modules with `experience.allowCode: true` and a
   trusted signature, served from the module artifact under a strict CSP.
3. The portal backend proxies `/api/ssp/modules/:module/*` to the module's API with a signed
   `X-SSP-User`/`X-SSP-Groups` (JWS, 60 s).
4. `GET /api/ssp/modules` is the discovery document; a `modules` notice refreshes it.
5. CLI module commands are data (`cli.ssp.io/v1 Commands`) handled generically, or
   `kubectl-ssp-<module>` binaries.
