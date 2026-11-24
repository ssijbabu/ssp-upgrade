# `kubectl ssp scaffold` and `kubectl ssp render`

Plan week 5 (days 21, 23 and 25).

## scaffold

```
kubectl ssp scaffold component <name> --type <ClusterComponentType> --app <application> [--trait <ClusterTrait>]...
```

- **Inputs** (read from the hub): the type's `parameters` and `environmentConfigs` schemas and
  `allowedTraits`; each named trait's `parameters` schema.
- **Output** (stdout): a `Component` in `app-<application>` with every parameter at its default and
  a comment (description, type, limits); required parameters without a default as `CHANGE-ME  #
  required`; optional ones without a default commented out. Then a `Workload` with an image
  placeholder and one HTTP endpoint, and the per-environment values as comments for release
  bindings.
- **Flags, not prompts:** the output is meant to be committed and reviewed, and flags work in
  scripts and the Backstage template alike. A trait the type does not allow is refused.

## render

```
kubectl ssp render <component> --env <environment> (--app <application> | -f <file>) [--binding <ReleaseBinding>]
```

Renders exactly what SSP will deliver, with the same engine (ADR-007): the component and workload
from the hub or from a local file (before committing), the type and traits from the hub, the
environment's gateway, and optionally a release binding's overrides. Prints the objects as YAML;
the object count, render cost and time go to stderr.

Example (the week 5 demo): scaffold `web-service` with `autoscaler`, set an image, render for
`dv`: a Deployment without a fixed replica count (the autoscaler patch removed it), a Service, an
HTTPRoute for `checkout-checkout-api.dv.ssp.local` and a HorizontalPodAutoscaler.
