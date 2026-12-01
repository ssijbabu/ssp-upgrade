# Status

Last updated: 2026-11-22 (weeks 12–25). Plan: [CAPI/Plan](https://github.com/ssijbabu/CAPI/tree/main/Plan) (25 weeks). Design: [SSP-0001](https://github.com/ssijbabu/CAPI/tree/main/enhancements/0001-self-service-platform-on-ocm).

**Where we are:** all 25 plan weeks are written. Weeks 1–11 are verified on the local hub. Weeks 12–25 are coded and their end-to-end tests pass on the local `np` and `pr` stacks (production stack, hardening, endpoints and traffic, dependencies, resources, release lines and adoption, observability, alerts, v1beta1). Items that need Azure, vSphere or real teams are listed under Open.

## Done

| Week | What | Verified |
|---|---|---|
| 1 | Maven/Quarkus/Java Operator SDK project; `ClusterType` and `KubernetesCluster` API with generated CRDs; local hub script (kind + OCM hub + Cluster API Docker provider + Gitea + Flux); `ssp-docker` ClusterClass and kindnet fixtures; `kubectl ssp` skeleton; Backstage plugin skeleton; docs, ADR-001 to 003 | A hand-made Cluster API cluster was imported into OCM automatically (`hack/import-demo.sh`) |
| 2 | Cluster controller (namespace + Cluster API `Cluster` from the type's topology, CNI through a ClusterResourceSet, status and phases); admission webhook (request rules, writes only from Flux); `kubectl ssp cluster list/get/create`; end-to-end harness; Backstage clusters list and cluster page | End-to-end on the local hub: Git commit to ready nodes in 115 s; direct `kubectl apply` refused; deletion leaves nothing |
| 3 | Registration with OCM (cluster sets on demand, importer access Role, `ManagedCluster`); add-on health and `Ready`; `ssp-baseline` platform add-on and its Placement; scale and upgrade; delete guard for placed applications; ordered deletion (leave OCM, delete machines, sweep orphaned work, namespace); `kubectl ssp cluster scale/upgrade`; Backstage "Request a cluster" template; ADR-004; lifecycle guide | End-to-end 6/6 on the local hub (Ready in 155 s, registered in `team-e2e` with its add-on, scale to 3 workers, upgrade, full cleanup). Three development clusters reached Ready. `kubectl ssp cluster upgrade` opened a Gitea pull request that was merged and rolled out. Re-verified on 2026-11-21 on a new machine (see below) |

| 4 | Application API: `Application`, `ApplicationType`, `Environment`, `PromotionPath`, `ClusterComponentType`, `ClusterTrait`, `Component`, `Workload`, `ComponentRelease`, `ReleaseBinding` with CEL rules and printer columns; `web-service`/`autoscaler` fixtures from OpenChoreo; fan-out and executor demos; Backstage catalog (clusters as team Resources), add-on health, request tracking; ADR-005, ADR-006 | `ApiValidationIT` (fixtures accepted, 10 invalid examples refused with their messages, releases immutable). **Exit check:** a hand-written `ManifestWorkReplicaSet` applied by Flux ran nginx on `payments-dv` and `payments-te` (`hack/fanout-demo.sh`), and Git removal removed it. A work running as a namespaced executor could not write elsewhere and reported it; OCM refused a hub user without `execute-as` (`hack/executor-demo.sh`) |
| 5 | Template engine on `cel-java` (OQ 3, ADR-007): OpenChoreo's `${...}` syntax, `includeWhen`, `forEach`, `oc_*` functions with OpenChoreo's exact naming, traits (creates, JSON patches, embedded), schema defaults and validation, cost/iteration/time limits; Flux one Kustomization per folder with scoped service accounts (`flux-platform` no longer cluster-admin); hub RBAC baseline; admission policy for `app-*`; Entra structured-authentication stub; `kubectl ssp scaffold component` and `kubectl ssp render`; Backstage Systems and Components in the catalog | 36 OpenChoreo engine cases pass unchanged; web-service + autoscaler renders in about 1.5 ms; 70 seeded large-input cases fail only with clear limit errors. Scaffolded YAML passes the hub's validation; `render` of web-service with autoscaler gives Deployment (no fixed replicas), Service, HTTPRoute, HPA. Fleet cannot write `app-*`; both policy rules hold, even for cluster admins |
| 6 | Application controller (hub namespace, team RoleBinding, cluster set bindings, platform Placement, `ns-<app>` work per cluster from the `ApplicationType`, safe deletion); Environment controller; `dv`/`te` environments and `dv-to-te` in fleet-np; `ssp-baseline` 0.2.0; Backstage Applications and Requests pages and "Onboard application" template (Gitea pull request); e2e split (pull request / nightly), cached kind image in CI, coverage report; onboarding guide | `ApplicationOnboardingIT` 5/5: onboarded through Git in seconds with the namespace, executor, Role, quota and network policy on all three clusters; team access only in its namespace; deletion waits for release bindings, then leaves nothing on hub or clusters. The Backstage template opened pull request #1 in the local Gitea; once a platform engineer merged it, `demo-shop` was Ready 4 s after Flux applied it, shown as Ready under Requests and as a System in the catalog; bad names are refused by the form |

| 7 | Release controller (Component + Workload → immutable `ComponentRelease` `<component>-<hash>`, type and trait specs frozen, generations recorded); binding controller (follow the latest release or pin one; `Placement` over the application's sets and the environment; `ManifestWorkReplicaSet` as `ssp-app-<app>` with rollout and Deployment feedback; no update when the render is unchanged; `Undeploy`); `Application.spec.repository` (Flux per application, may write only its namespace); environments follow cluster changes at once; webhook certificates from a local CA, 24 h, reloaded; `kubectl ssp status` and `tree`; Backstage component page with releases and bindings; authoring guide | **Exit check:** the `checkout` repository (`hack/app-repo.sh checkout`) was applied by Flux and `checkout-api` ran on `payments-dv` only, delivered by `ManifestWork`. `DeliveryIT` 5/5: a merge runs the component on dv only; a new merge rolls out a new release; placements follow team, shared and both sets; ten Flux re-syncs leave the replica set's generation unchanged; removing a binding file removes the component from its clusters. Certificate rotation: 193 webhook calls during a renewal, none failed (`hack/webhook-cert-rotation.sh`) |
| 8 | Per-cluster health from OCM status feedback (well-known Deployment status plus JSON paths): Available, Progressing, Degraded, NotApplied, Unknown (cluster unreachable); `Ready` only when every cluster is fully rolled out; Flux waits on SSP (`wait: true`); release binding admission webhook validates overrides against the release's frozen schemas; file overrides (web-service mounts them, restarts on change); `kubectl ssp status` per-cluster table; Backstage health per cluster and overrides against release defaults; status reference; performance baseline | **Exit check:** a binding's status shows health per cluster and Flux reports the application not ready while a binding is not (`BindingLifecycleIT` 4/4: a stuck rollout flips Ready and Flux; an invalid override is refused at admission and Flux shows why; Undeploy removes pods, Active restores them; deleting the binding removes its delivery). A stopped cluster showed as Unknown in the hub and Backstage. Baseline: 50 components, 150 Deployments on 3 clusters, all available 119 s after the push ([performance](docs/dev/performance.md)) |
| 9 | Release binding webhook enforces `PromotionPath`s (a `te` binding must pin a release Ready in `dv`; checked on create and on release change, for every writer); one Flux Kustomization per repository folder (a refused `te` binding no longer blocks the `dv` fix); progressive rollouts with Progressing/Degraded condition rules; webhook high availability (2 replicas, leader election, PodDisruptionBudget); release history; `kubectl ssp promote` (pull request) and `history`; Backstage "Promote to te"; promotion guide | **Exit check:** `PromotionIT` 4/4: a `te` binding is refused while the release is unhealthy in `dv` and accepted once it is healthy; the rollout reached one `te` cluster at a time. Killing the webhook leader let no write through (130 of 130 refused by the other replica) |
| 10 | `BuildTemplate` and `BuildRun`; build controller (Argo Workflow by ManifestWork to a build cluster as `ssp-builds/ssp-builder`, digest by status feedback, written to the Workload); builds on new commits (Flux Receiver and Gitea push webhook); `KubernetesCluster.spec.plane`, `local-build` type and `np-build`; Argo Workflows add-on; local registry in the hub with a `localhost:5000` proxy add-on; kaniko Dockerfile template with layer cache; `kubectl ssp build run/list/logs`; Backstage builds table; builds guide | **Exit check:** `BuildIT` (tag `builds`): a push builds on `np-build`, the digest comes back through status feedback and a new release runs in `dv`; the cached second build is faster (60 s → 31 s); a push that does not change the source makes no new release |
| 11 | Nested SPIRE (ADR-008): root server on the hub, one server per cluster attesting with its OCM add-on certificate (`x509pop`, no join token), node agents by projected tokens, SPIFFE CSI driver, `ClusterSPIFFEID` per namespace and service account; SSP declares each cluster's hub entry; keyless signing in the build (JWT-SVID → Fulcio → timestamp authority, no key); `ssp-image-policy` add-on (Sigstore policy-controller) refuses unsigned SSP-registry images in application namespaces (SSP labels them); one-hour OCM agent certificates (`ssp-baseline` 0.3.0, `hack/short-lived-certs.sh`); `NoSecretsCheck` after every e2e class; identity overview, SR-5 inventory, secrets guide | **Exit check:** `IdentityIT` 3/3: a pod on each of the four clusters gets `spiffe://np.ssp.internal/ns/<ns>/sa/default`; every cluster refuses an unsigned registry image ("no signatures found"); public images are only warned about. `BuildIT` 3/3 with signing on: each build signs in 1–2 s, its image is admitted and runs Ready in `dv`; cached build 65 s → 39 s. No Secret in any application namespace on the hub or the clusters. All four clusters run on one-hour OCM certificates and stay Available |
| 12 | Second stack `pr-hub` (`SSP_STACK=pr`); `kubectl ssp release export` (release, pr binding, evidence) as a pull request to `releases-pr`; Operator approval (code owners), merges signed by Gitea and verified by Flux; production admission (only Flux writes application kinds; exported releases only); rebuild from the recorded commit; change windows; Backstage production view; ADR-009, production guide, Operator runbook | `ProductionIT` 3/3 on `pr-hub`: a release healthy in `te` is exported, approved by an Operator, merged (signed by Gitea), rebuilt on `pr-build` from its recorded commit and runs in `pr`; even the hub admin cannot write application kinds; an unsigned push to `releases-pr` is not applied. `hack/isolation-check.sh`: isolation holds |
| 13 | AKS provider (CAPZ managed cluster, workload identity and OIDC issuer always on) and VKS provider (Supervisor, team vSphere Namespace, kubeconfig copied to the hub); cloud cluster types and an AKS ClusterClass (not applied locally); cost estimate per size; cluster types guide | Unit tests (render). Not run against Azure or vSphere |
| 14 | Retry back-off and rate limits on every controller; Prometheus fleet metrics; Events; upgrade check (`UpgradeIT`, `hack/upgrade-check.sh`); Operator and SRE runbooks | `UpgradeIT` passes: restarting SSP re-renders every binding and every `ManifestWorkReplicaSet` keeps its generation. `hack/upgrade-check.sh` (real image change) not run |
| 15 | Walkthrough for teams; pilot checklist | People work (pilot team) not applicable locally |
| 16 | Threat model; hub-side scale test (`hack/scale-test.sh`, 50 simulated clusters, 2,000 works); backup and restore; release notes v0.1.0 | Documents and scripts written; scale test, backup and restore not run yet |
| 17 | `ClusterEndpointType` per protocol: visibilities project, namespace, internal, external (network policies, routes on internal and external gateways); `ssp-gateway` add-on (Gateway API, kgateway); endpoint addresses in status; required-labels policy (`ssp-baseline` 0.4.0); `kubectl ssp endpoints` | `EndpointIT` 3/3: the binding reports each endpoint's address; a `project` endpoint is reachable inside the application only; an `external` one through the external gateway |
| 18 | Canary releases with weighted backends; gRPC/TCP/UDP routes; Flux commit statuses; isolation check and two-stack workflow; Renovate; hub resilience | `CanaryIT`: the canary took about 10 % of 200 requests through the external gateway; Flux commit statuses, Renovate and hub resilience not exercised |
| 19 | Dependencies resolved per environment into environment variables; `allowedCallers` and network policy; connections in status; `kubectl ssp deps`; OCM upgrade rehearsal script; cluster removal runbook | `DependencyIT`: the caller gets its dependency's URL as an environment variable and is refused by a target that does not allow it. OCM upgrade rehearsal not run |
| 20 | `ClusterResourceType` and `Resource` (delivered, ready through status feedback, outputs); bindings wait for and receive resources; postgres type (local; Azure variant untested); `kubectl ssp resources` | `ResourceIT`: a postgres `Resource` becomes ready; the binding that uses it waits, then gets its outputs as environment variables |
| 21 | Release lines; read-only adoption of an existing namespace; resource export to production; standalone workflows; cost labels | `LinesAndAdoptionIT` 2/2: two release lines run side by side in one environment; an existing namespace is adopted read-only. Standalone workflows and resource export are unit-tested only |
| 22 | `ssp-telemetry` add-on (OpenTelemetry), Prometheus and Loki on the hub; SSP observer API (TokenReview + SubjectAccessReview); `kubectl ssp logs` and `metrics` | `ObservabilityIT`: the team reads its component's logs from every cluster through the observer API; someone without access is refused |
| 23 | `alert-rules` trait; rules synced to Prometheus; Alertmanager to the SRE channel and to SSP incidents; per-environment switches | `AlertIT`: an alert from a team's trait reaches the SRE channel and opens an incident on the binding |
| 24 | Shared-cluster isolation test (two teams on `shared-te`); onboarding checklist | `SharedClusterIT` 3/3 on `shared-te`: pods cannot reach the other team; each executor writes only its own namespace; each team reads only its own application on the hub |
| 25 | `ssp.io/v1beta1` served and stored beside deprecated `v1alpha1` (same schema, conversion None); conversion tests; disaster recovery drill script; release notes v0.2.0 | `ConversionIT`: every SSP object reads the same through `v1alpha1` and `v1beta1`; an object written as `v1beta1` reads back as `v1alpha1`. Disaster recovery drill not run |

**Portal redesign (2026-11-23):** the Backstage portal now follows OpenChoreo's. Each persona (developer, platform engineer, Operator, SRE) gets its own home page and navigation, switched with "View as". The component page has Build, Deploy (dv → te → pr), Releases, Endpoints, Dependencies, Logs, Metrics and Incidents tabs. The Create page and 13 templates cover application, component, resource and cluster, plus every platform kind; each opens a pull request. There are also Platform, Builds, Incidents and Health pages. Checked against the local stacks:
- All backend routes answer 200, and logs and metrics come back through the observer.
- Each template and portal action opened a correct pull request in the local Gitea: component, resource and trait templates; undeploy, promote and export to production. The test pull requests were closed afterwards.
- "Build now" started a build run.
- Every page renders in Chromium for each persona.
- 28 backend and 2 frontend unit tests pass, and the workspace type-checks.

The portal still uses one Gitea token and its own hub identity (ADR-003, threat model T12).

Unit tests: 272 (api 11, template 136, controllers 107, cli 18) and 11 Backstage backend tests, all passing; the Backstage plugins type-check. Coverage (JaCoCo, `target/site/jacoco/`): template 88 %, controllers 86 % of lines. End-to-end: `pr` suite (API validation, onboarding, delivery, binding lifecycle, promotion, identity, cluster smoke), `builds` suite (BuildIT, UpgradeIT), weeks 17–25 classes, `stack-pr` suite (ProductionIT, needs `pr-hub`) and `nightly` suite (cluster lifecycle); the no-Secrets check runs after every class.

### Findings worth knowing (all handled in code or scripts)

- OCM's importer cannot read a cluster's kubeconfig Secret by default: SSP creates a Role for that one Secret per cluster.
- OCM's importer must use the `render-auto` renderer (set in `hack/kind-up.sh`), otherwise it needs a per-cluster Secret with a bootstrap credential (SR-5).
- A cluster must leave OCM while it still runs; OCM only finishes once the cluster's work agent removed its `ManifestWork`s.
- `kind load docker-image` (kind 0.31) fails with the v1.36 node image; `hack/deploy-ssp.sh` imports into containerd directly.
- Java rejects a self-signed webhook certificate without a subject; the cert-manager Certificate sets a common name.
- **The operator framework adds its finalizer by server-side apply of a new, empty object.** Any default spec in the Java class was applied over the real object (an `Application`'s `clusterSets` reset to `[]`; `KubernetesCluster` `size`/`stack` co-owned by the controller). No kind creates a default spec any more; `NewObjectsHaveNoSpecTest` guards it.
- OCM's work agent holds Kubernetes' `admin`, which cannot write ResourceQuotas or LimitRanges; `ssp-baseline` 0.2.0 adds them through OCM's `aggregate-to-work` label.
- `verbs: ["*"]` on `manifestworks` includes `execute-as` (any executor). OCM checks `execute-as` only for works written directly, not for a `ManifestWorkReplicaSet`'s works; SSP's admission policy closes that gap.
- Removing a Flux Kustomization's path from Git prunes nothing (the path is reported missing): remove files, not folders.
- **OCM v1.4.0 sometimes creates two ManifestWorks for one cluster** from a ManifestWorkReplicaSet under load (fixed upstream after the release, ocm#1781). SSP reports such a cluster once; remove the workaround with the next OCM release.
- Stopping a Docker-provider cluster's containers can give its load balancer a new IP address and break the cluster: start the load balancer first.
- The operator SDK keeps only one generated RBAC rule per API group, resource and verb: rules that differ only in `resourceNames` must be one rule.
- Removing a cluster set from an Application deletes its namespace (and what runs there) from that set's clusters; adding it back recreates both within a few minutes.
- cel-java needs protobuf-java 4.36.2 (pinned in the parent pom; Quarkus's BOM has 4.35) and has no cost API: SSP counts evaluated nodes.
- **Week 11:** SVIDs cannot sign images (no code-signing key usage; cosign and every verifier require it), hence Fulcio's `spiffe` issuer. Policy-controller 0.15 cannot verify Sigstore bundles for images, so builds sign in cosign's legacy format. OCM's add-on certificate signer needs an RSA CA key. OCM add-on templates replace every `{{ }}` they do not know with nothing (the `ClusterSPIFFEID` goes by `ManifestWorkReplicaSet`). The work agent needs extra rights for CSIDrivers, ClusterSPIFFEIDs, policy CRDs and the Klusterlet (aggregated ClusterRoles in the add-ons), refuses ephemeral CSIDrivers without OpenShift's profile label, and only accepts server-side-apply field managers starting with `work-agent`. OCM renews a client certificate only near its end, so a new expiry needs a forced renewal.
- **The image policy pins tags to digests** in every application namespace (policy-controller's mutating webhook resolves them at admission; its validator refuses tags it cannot resolve). Deployments on clusters show `image:tag@sha256:...`; a tag that does not exist is refused at apply time (NotApplied) instead of rolling out and hanging. Stable under re-applies (the work agent compares its own hash, not the live image).
- **A finished build's ManifestWork re-ran the build:** once Argo's TTL removed the Workflow, the work agent created it again (every hour). SSP now deletes a build's work when it finishes, with the Workflow orphaned until its TTL.
- An invalid file in the platform repository stops the `platform` Kustomization, and with it every fleet Kustomization that depends on it (seen in week 11: a bad add-on blocked application changes for minutes). Validate platform changes with `kubectl apply --dry-run=server` before merging.

## Pending

### Decided on 2026-11-21

- **OQ 8:** keep `ssp.io` as the API group. **OQ 9:** keep Cluster API's kubeconfig Secret on the hub, readable by OCM's importer only (as built). **OQ 10:** a platform engineer approves every `fleet-np` request; no automatic merge (as built). Recorded in the KEP and plan (CAPI repo).
- **OQ 3:** templates render with `cel-java` (ADR-007); recorded in the KEP and plan.

### Not done in weeks 1–6

- **Hub dashboards (plan days 17 and 36):** Prometheus on the hub with cluster, OCM-condition, add-on and work panels is not built. Backstage shows the same health live (clusters, add-ons, per-cluster binding health); observability proper is plan week 22.
- **Performance with 10 clusters (day 39):** measured with the 3 local clusters only.
- **Dex in kind (day 23):** not built; RBAC is tested with impersonation, and `config/auth/structured-authentication.yaml` is the Entra ID starting point ([hub-access](docs/dev/hub-access.md)).
- **CI on GitHub:** the pull-request and nightly workflows are written (suite split, cached kind image) but have never run on GitHub, so "ten consecutive green runs" (day 30) is open.
- **People items:** team API review, demos and stakeholder summaries (days 19, 20, 25, 30) are for the team; the scripts and tests they would show are in place (`hack/fanout-demo.sh`, `kubectl ssp render`, `ApplicationOnboardingIT`).
- `kubectl ssp` native binary (needs GraalVM); Error Prone in the build; Backstage impersonation of the signed-in user (ADR-003).

### Open from weeks 9–11

- **DeliveryIT is red since week 11:** `placementsFollowTheApplicationsClusterSets` gets no `te` placement decisions (and the last test fails after it). Not diagnosed yet; the test run was stopped to move on. BindingLifecycleIT was not rerun after its stuck-rollout image change.
- **Needs Azure (not possible locally):** SPIRE OIDC issuer as an Entra federated credential and a pod reading Key Vault with no stored credential (day 53); Secrets Store CSI driver add-on and workload identity on AKS (day 54). The secrets guide marks both as coming.
- **Backstage signature and provenance per release (day 53):** not built; the build's signer is fixed by the build template and checked by the clusters, but SSP does not record it on the release yet.
- **Rotation watch (day 52):** payments-te renewed its one-hour certificate on its own at 11:18 UTC (new one valid to 12:18) and stayed Available; the plan's two-hour watch of all clusters is not recorded.
- `kubectl ssp release export` to `releases-pr` (week 9) is not built; it belongs with the production stack (week 12).
- Build clusters share the trust domain: a compromised cluster's SPIRE server could mint the build runner's ID (ADR-008). Production: build clusters in their own trust domain.

### Decided on 2026-11-22

Recorded in the KEP and plan (CAPI repo); reasons in [docs/dev/identity.md](docs/dev/identity.md).

- **OQ 2 (VKS bootstrap token):** no SPIRE join token. Clusters attest with the certificate OCM issues to their `ssp-spire` add-on (as built, ADR-008).
- **OQ 1 (Git host authentication):** a Git host with Entra federation (Azure DevOps), so Flux stores nothing; a GitHub App key in Key Vault only if GitHub is required.
- **OQ 4 (image pulls on VKS):** the kubelet service-account-token credential provider with Entra federation; no stored pull secret.
- **OQ 6 (SR-9 scope):** SR-9 covers `fleet-pr` and `platform` tag changes as well as application releases.

### To do: not yet run or exercised (weeks 12–25)

- [ ] **Scale test (week 16):** run `hack/scale-test.sh` (50 simulated clusters, 2,000 works) and record the hub's numbers.
- [ ] **Backup and restore (week 16):** run `hack/backup.sh` and `hack/restore.sh` against a hub and check that it comes back.
- [ ] **Upgrade check with a real image change (week 14):** run `hack/upgrade-check.sh` (`UpgradeIT` covers only a restart).
- [ ] **OCM upgrade rehearsal (week 19):** run `hack/ocm-upgrade-rehearsal.sh`.
- [ ] **Disaster recovery drill (week 25):** run `hack/dr-drill.sh`.
- [ ] **Flux commit statuses (week 18):** check that `hack/manifests/flux-notifications.yaml` posts statuses to Gitea commits.
- [ ] **Renovate (week 18):** run `renovate.json` against the repositories.
- [ ] **Hub resilience (week 18):** exercise a hub outage and recovery.
- [ ] **Standalone workflows and resource export (week 21):** end-to-end tests (only unit-tested now).
- [ ] **AKS and VKS providers (week 13):** run against Azure and vSphere (only unit-tested render now).
- [ ] **Pilot (week 15):** run the walkthrough and pilot checklist with a real team.

### Open after week 25 (need infrastructure or people)

- **Azure:** Entra federation for Flux, ACR and Key Vault; Key Vault through the Secrets Store CSI driver; AKS clusters from `aks-standard`/`aks-private`; Azure Database for PostgreSQL resources; root keys in Key Vault (Fulcio `kmsca`, TSA `kms`, SPIRE).
- **vSphere:** VKS clusters; their OCM join (the importer only imports clusters whose Cluster API objects are on the hub).
- **OCM:** klusterlets on SPIFFE identities (not in OCM v1.4.0; [tracking](docs/dev/ocm-tracking.md)).
- **People:** pilot, teams two and three in production, Operator approvals, demos and retros.
- **Observability cluster:** locally the backends run on the hub; a real stack uses `np-observe`/`pr-observe` with OpenSearch and mTLS from the collectors.
- Backstage: logs, metrics, alerts, resources and dependency views beyond the component page (endpoints, canary) are not built.
- Threat model findings T8 (build trust domain), T11 (root keys), T13 (platform image digests).

## Resuming on a new machine

The local hub does not move between machines; rebuild it.

**Needs:** Docker with **at least 16 GB of memory and 8 CPUs** (8 GB was not enough for the hub plus three local clusters during an upgrade: the hub's controllers lost leader election), Java 25, kind 0.31+, kubectl, flux 2.9+, git, gh. Optional: GraalVM for the native CLI, Node.js 24 for Backstage. Java and flux install fine without root (tarball/install script into `~/.local`).

If `kubectl` comes from snap, it sometimes prints nothing to a non-terminal; pipe it through `cat`.

```bash
git clone https://github.com/ssijbabu/ssp-upgrade.git && cd ssp-upgrade

./mvnw verify                       # build and unit tests
hack/kind-up.sh                     # local hub: OCM, Cluster API, Gitea, Flux, SSP (~10 min)
./mvnw -Pe2e verify -pl e2e -am     # end-to-end (about 5-10 min)
hack/dev-clusters.sh                # payments-dv, payments-te, shared-te
```

`.local/gitea.env` (Gitea users and tokens) is created by `hack/kind-up.sh` and is not in Git.

## State on the current machine

Local hub `hub` is running (context `kind-hub`) with `payments-dv`, `payments-te`, `shared-te` and the build cluster `np-build` Ready on v1.36.1, identity on the hub (`ssp-identity`) and on every cluster, environments `dv` and `te`, applications `demo-shop` and `checkout` (repository `ssp/checkout` in Gitea; `checkout-api` runs on `payments-dv`). The portal runs locally from `portal/app`, a Backstage app with the SSP plugins as workspace packages: `portal/app/start.sh` (installs the dependencies on first run; pull requests go through the Git provider module, so it needs no Git token), then http://localhost:3001 (port 3001 because Gitea has 3000; settings in `portal/app/app-config.local.yaml`). Needs Node.js 24 and Yarn (`corepack enable`).

## Git host contract (ADR-015)

Implemented with the Gitea provider (2026-11-30): `GitHost`, `PlatformRepositories` and
`GitProviderRegistration` (core kinds); the contract and router in the SDK (`io.ssp.sdk.git`); the
`git-gitea` module (pull requests, files, activity, host status, approval rules, the `ssp/approval`
check); the portal, CLI, production-stack and progressive-delivery modules on the router; one
`fleet` repository with `np/` and `pr/` (both hubs moved with `hack/migrate-fleet.sh`, `fleet-np`
and `fleet-pr` archived); a second Git host (`gitea-labs`); the production hub verifies `fleet`
and suspends production while `PolicyEnforced` is false. Checked on both local hubs: the portal's
cluster template opens its pull request in `fleet/np/` (or `fleet/pr/` from the production portal);
`ssp/approval` fails until the folder's group approves (an Operator cannot approve `np/`); turning
off the branch's required check suspends production with a critical incident, and turning it back
on resumes it. Not built: the GitHub, GitLab and Azure DevOps providers, `manageSettings: true`,
signed artifacts, and creating repositories from a template. The end-to-end suite has not been run
against the new layout.

## Upgrade to core and modules (ssp-upgrade plan, weeks 1-18)

Code for every week is in place (see the commits "Week ..."): ADRs 0010-0014; module framework API;
core v1beta2 with extension sections, readiness gates and the conversion webhook; the module manager;
render hooks; modules split out with their packages and charts; portal slots, declarative views,
module proxy and discovery; coded bundles and `@ssp/module-ui`; CLI `run` and `module`; conformance
suite; the out-of-tree autoscaling module (`../ssp-module-autoscaling`); cut-over scripts.

Not done yet: no test was run for the upgrade (unit, end-to-end, conformance), the cut-over has not
been rehearsed, the core-only and module test stacks are not in CI, and tests written for the
earlier layout under core/ and modules/ still use the old fields and need updating.
