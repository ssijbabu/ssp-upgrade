# Authoring components

For application teams. A component is one deployable part of your application: an API, a worker,
a web front end. You describe it in your application's repository; SSP releases and delivers it.

## The files

```
deploy/
├── components/checkout-api.yaml     Component + Workload
└── bindings/
    ├── dv/checkout-api.yaml         ReleaseBinding: follow the latest release in dv
    └── te/checkout-api.yaml         ReleaseBinding: a pinned release in te
```

Flux applies `deploy/` into your hub namespace `app-<application>` (the Application's
`spec.repository`), and nothing else: other namespaces and kinds are refused.

Start a component with `kubectl ssp scaffold component <name> --type <type> --app <application>
[--trait <trait>]...` and check it with `kubectl ssp render <name> --env dv -f <file>` before you
commit.

## Component: type, parameters, traits

```yaml
apiVersion: ssp.io/v1alpha1
kind: Component
metadata:
  name: checkout-api
spec:
  type: web-service            # a ClusterComponentType the platform publishes (kubectl get cct)
  parameters:                  # the type's parameter schema; defaults fill the rest
    port: 8080
  traits:                      # optional behaviour the type allows (kubectl get ctrait)
    - name: autoscaler
      parameters: {minReplicas: 1, maxReplicas: 3}
```

- **Type:** what kind of workload and which objects it becomes. It cannot change later.
- **Parameters:** checked against the type's schema; unknown fields are errors.
- **Traits:** add objects (the autoscaler adds a HorizontalPodAutoscaler) or change the type's
  objects (it removes the fixed replica count). Use `instanceName` to add the same trait twice.

## Workload: what runs

```yaml
apiVersion: ssp.io/v1alpha1
kind: Workload
metadata:
  name: checkout-api
spec:
  component: checkout-api
  container:
    image: registry.example.com/payments/checkout-api@sha256:...   # by digest, ideally
    env: [{name: LOG_LEVEL, value: debug}]
  endpoints:
    http: {type: HTTP, port: 8080, visibility: [project]}
```

Builds write the image and set the annotation `ssp.io/source-commit` (plan week 10).
`visibility: [external]` needs the gateway add-on (plan week 17).

## Releases

Every change to a component or its workload creates a **ComponentRelease** `<component>-<hash>`:
a frozen copy of the component, its workload and the type and traits as they were. A release
never changes; a type changed later by the platform does not change it. A change that does not
render (for example a web-service without endpoints) creates no release; the component's
`Released` condition says why.

`kubectl get componentreleases -n app-<application>` lists them; `kubectl ssp status <component>
--app <application>` shows releases and bindings together, and Backstage shows them on the
component's page.

## Bindings: where and how it runs

```yaml
apiVersion: ssp.io/v1alpha1
kind: ReleaseBinding
metadata:
  name: checkout-api-dv
spec:
  component: checkout-api       # follow the latest release (dv), or
  # release: checkout-api-13a30ad9e6   # pin one (te and later: promotion, plan week 9)
  environment: dv
  overrides:
    parameters:                 # the type's per-environment values (environmentConfigs)
      resources: {cpu: 50m, memory: 128Mi}
    traits:                     # per-environment values of each trait, by instance name
      autoscaler: {maxReplicas: 2}
    env:                        # extra or replaced environment variables
      - {name: LOG_LEVEL, value: info}
  rollout:
    type: Progressive           # All (default), Progressive or ProgressivePerGroup
    progressive: {maxConcurrency: 1}
  state: Active                 # Undeploy removes it from the clusters and keeps the binding
```

The binding runs the release on every cluster of your application's cluster sets that belongs to
the environment. It is **Ready** when every such cluster runs it with all replicas available;
`kubectl ssp tree <binding> --app <application>` shows each cluster's objects and their state.

To stop running a component in an environment, delete the binding file (or set `state:
Undeploy`). To remove an application, delete its bindings first: SSP will not remove an
application that still has bindings. Removing a cluster set from your Application removes your
namespace, and everything running in it, from that set's clusters.

## Images on the clusters

Every cluster checks images in your namespaces when pods are created:

- An image from the stack's registry must be signed by an SSP build; anything else is refused.
- A tag is pinned to its digest at admission, so the Deployment on the cluster shows
  `image:tag@sha256:...`. A tag that does not exist is refused when SSP applies the Deployment:
  your binding shows the cluster as NotApplied with the reason.
- Images from other registries are allowed for now, with a warning.
