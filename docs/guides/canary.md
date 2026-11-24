# Canary releases

For application teams. Let a new release take part of the traffic before it takes all of it (plan
week 18).

```yaml
apiVersion: ssp.io/v1alpha1
kind: ReleaseBinding
metadata: {name: web-te}
spec:
  component: web
  environment: te
  release: web-4f2a9c1b07          # what runs now
  traffic:
    canaryRelease: web-9d81e0c3aa  # the new release
    canaryWeight: 10               # percent of the gateway traffic
```

The canary runs as `<component>-canary`, with its own Deployment and Service. The `internal` and
`external` routes send `canaryWeight` percent of their requests to it. Calls inside the cluster
(`project`, `namespace`) still go to the main release.

| To | Do this |
|---|---|
| Watch it | Look at the canary's health on the component page in Backstage |
| Shift more traffic | Raise `canaryWeight` |
| Promote it | Set `release` to the canary's release and remove `traffic` |
| Roll back | Remove `traffic` |

All of these are commits.

In production a canary needs an Operator's approval, like any other change (export the binding
with the canary's release).
