# Builds

For application teams. SSP builds your component's image from your repository on every push to
`main`, and runs it in `dv` as a new release.

## Turn it on

In the component, say how to build it; in the Workload, leave the image out (the build writes it):

```yaml
apiVersion: ssp.io/v1alpha1
kind: Component
metadata:
  name: checkout-api
spec:
  type: web-service
  build:
    template: dockerfile          # a BuildTemplate the platform publishes (kubectl get buildtemplates)
    path: services/api            # the build folder in your repository
    parameters: {dockerfile: Dockerfile}
---
apiVersion: ssp.io/v1alpha1
kind: Workload
metadata:
  name: checkout-api
spec:
  component: checkout-api
  container:                      # no image: the build sets it
    env: [{name: LOG_LEVEL, value: debug}]
```

Do not set `image` in Git for a built component: Flux would set it back on every sync.

## What happens on a push

1. Flux fetches your repository (at once through the push webhook; otherwise within 30 seconds).
2. SSP starts a `BuildRun` `<component>-<commit>` for each component with `spec.build`.
3. The build runs on the stack's build cluster as an Argo Workflow: it clones the commit, builds
   the folder's Dockerfile with kaniko (no Docker daemon, no privileges) and pushes the image.
4. The build signs the image with its own identity (no key; see [Secrets](secrets.md) and
   [ADR-008](../adr/0008-workload-identity-and-signing.md)). Clusters refuse unsigned images from
   the registry.
5. SSP reads the image's digest from the workflow and writes it to your Workload, with the commit.
6. That makes a new ComponentRelease; your `dv` binding follows it.

A finished build's pods are kept for ten minutes (logs with `kubectl ssp build logs`), its
workflow for an hour.

Builds are reproducible: a push that does not change the build folder produces the same digest,
and nothing is redeployed. Layers are cached per component, so later builds are faster: put slow
steps (dependency installs) before the `COPY` of your source so that they stay cached. In the
end-to-end test a 25-second dependency step takes a build from 60 s to 31 s on the second push.

## Commands

```
kubectl ssp build run checkout-api --app checkout [--revision <commit>] [--wait]
kubectl ssp build list checkout-api --app checkout
kubectl ssp build logs <buildrun> --app checkout
kubectl -n app-checkout get buildruns
```

Backstage shows the builds on the component's page. A failed build keeps the previous release
running; its message and logs say why.

## Templates

| Template | Builds | Parameters |
|---|---|---|
| `dockerfile` | The Dockerfile in `spec.build.path`, with kaniko | `dockerfile` (default `Dockerfile`) |

Platform engineers publish templates in the `platform` repository (`build-templates/`): an Argo
Workflow with `${...}` expressions (variables `build`, `metadata`, `parameters`) that outputs the
image digest as the global parameter `digest`.
