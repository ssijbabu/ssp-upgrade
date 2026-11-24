# Release notes

## v0.2.0 (beta, `ssp.io/v1beta1`)

**API.**
- Every kind is served as `ssp.io/v1beta1` and stored as `v1beta1`. It has the same fields as
  `v1alpha1`, which is still served with a deprecation warning.
- No conversion webhook is needed (`conversion: None`). Existing objects read the same through
  both versions (`ConversionIT`).

**New since v0.1.0 (weeks 17–24):**
- **Endpoints:**
  - visibilities `project`, `namespace`, `internal` and `external`, through `ClusterEndpointType`s for HTTP, gRPC, TCP and UDP
  - network policies, and routes on the internal and external gateways (Gateway API, kgateway)
  - addresses in the binding's status; `kubectl ssp endpoints`
- **Traffic:** canary releases with weighted backends (`spec.traffic`).
- **Dependencies:**
  - `dependencies` resolved per environment into environment variables
  - `allowedCallers` for other applications; `kubectl ssp deps`
- **Managed resources:**
  - `ClusterResourceType` and `Resource`, ready through status feedback
  - bindings wait for the resources they use and receive their outputs
  - `kubectl ssp resources`; export to production
- **Release lines:** several releases of a component in one environment.
- **Adoption:** read-only bindings to workloads already running in a namespace.
- **Standalone workflows:** BuildTemplates run without a component.
- **Observability:**
  - collectors on every cluster, with Prometheus and Loki
  - SSP's observer API, authorised by hub RBAC; `kubectl ssp logs` and `metrics`
- **Alerts:**
  - the `alert-rules` trait, Alertmanager routing to the SRE channel
  - incidents on bindings, with per-environment switches
- **Operations:**
  - Flux commit statuses
  - isolation check between the stacks
  - Renovate for platform versions
  - OCM upgrade rehearsal
  - disaster recovery drill
  - shared-cluster isolation test

**Upgrade from v0.1.0:**
1. Run `hack/upgrade-check.sh` in non-production first.
2. Expect intended rendering changes:
   - routes move from the web-service type to the endpoint types
   - network policies per endpoint
   - new releases freeze their endpoint types
3. Existing releases keep rendering as before.

**Known limits:**
- The Azure items:
  - Entra federation for Flux, ACR and Key Vault
  - Key Vault through the CSI driver
  - AKS and VKS on real infrastructure
  - Azure Database for PostgreSQL
- Klusterlets on SPIFFE identities waits for OCM.
- The local observability backends run on the hub, not on an observability cluster.

## v0.1.0 (alpha, `ssp.io/v1alpha1`)

The first release: what the KEP's alpha needs, on local stacks (kind) and with AKS and VKS
providers written but not yet run on Azure or vSphere.

**Clusters (weeks 1–3, 13).**
- `ClusterType` and `KubernetesCluster`, requested through Git (`fleet-np`, `fleet-pr`) and
  approved by platform engineers.
- Created with Cluster API: local (Docker), AKS (CAPZ) and VKS (Supervisor).
- Registered with OCM automatically; add-ons must be healthy before a cluster is Ready.
- Scale, upgrade and ordered deletion.

**Applications (weeks 4–9).**
- Applications, components, workloads, frozen releases and release bindings.
- OpenChoreo-compatible templates on `cel-java`.
- Delivery by `ManifestWorkReplicaSet` with executors and per-cluster health.
- Overrides validated at admission.
- Promotion paths enforced at admission; `kubectl ssp promote` and `history`.

**Builds and identity (weeks 10–11).**
- Builds on a build cluster (Argo Workflows, kaniko), started by pushes.
- Workload identity with nested SPIRE, without join tokens.
- Keyless image signing, checked on every cluster.
- No Secrets in application namespaces.
- One-hour OCM agent certificates.

**Production (week 12).**
- A second stack whose only way in is `releases-pr`: `kubectl ssp release export`, Operator
  approval, signed merges.
- Admission that only Flux passes on the production hub.
- Rebuild from the commit, and change windows.

**Operations (weeks 14–16).**
- Retry back-off and rate limits on every controller.
- Prometheus fleet metrics, and Events.
- Upgrade check.
- Operator and SRE runbooks.
- Threat model, hub-side scale test, and backup and restore.

**Known limits:**
- AKS and VKS have not run against Azure or vSphere.
- VKS clusters need a manual OCM join.
- Build clusters share their stack's trust domain (threat T8).
- Images from registries other than SSP's are only warned about.
- The KEP's Azure items (Entra federation, Key Vault through the CSI driver) are open.
