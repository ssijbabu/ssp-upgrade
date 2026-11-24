# Release lines, adoption, workflows and cost

For application teams. Four things from plan week 21.

## Release lines: several releases in one environment

Each line is a binding with its own `line`. It runs as `<component>-<line>`, with its own
Deployment, Service and endpoints:

```yaml
# deploy/bindings/dv/web-v1.yaml
spec: {component: web, environment: dv, release: web-4f2a9c1b07, line: v1}
# deploy/bindings/dv/web-v2.yaml
spec: {component: web, environment: dv, release: web-9d81e0c3aa, line: v2}
```

Use it for API versions that live side by side. To move traffic gradually instead, see
[canary releases](canary.md).

## Adoption: see what already runs

A team that runs a workload outside SSP can bind it read-only first (principle P6):

```yaml
spec: {component: web, environment: dv, adopt: {namespace: legacy-web}}
```

SSP renders the component and only reads the Deployment of the same name in `legacy-web`. It
reports the health per cluster and changes nothing: no labels, no rollout, no deletion when the
binding goes.

A platform engineer first grants the application's executor access in that namespace: a
RoleBinding to `edit` for `ssp-app-<application>`. OCM v1.4 checks the rights to apply every
manifest, read-only ones included. The work still only reads: OCM's `ReadOnly` update strategy. To take the workload over, move it to a normal
binding.

## Standalone workflows

Some jobs build nothing: create a repository, produce a report, run a migration. Run a
`BuildTemplate` without a component:

```yaml
apiVersion: ssp.io/v1alpha1
kind: BuildRun
metadata: {name: weekly-report-2027-04-19}
spec: {template: report, parameters: {title: Weekly report, lines: 5}}
```

It runs on the build cluster. `kubectl ssp build logs` shows its output.

## Cost

Every namespace on the clusters carries `ssp.io/team` and `ssp.io/application`, and every workload
carries `ssp.io/component`. The cost tooling groups by these labels, giving cost per team and per
application:

- OpenCost on the observability cluster locally
- Azure Cost Management exports in Azure, where the same labels are AKS cost tags

The Backstage cost estimate for a cluster comes from its type (`monthlyCost` per size).
