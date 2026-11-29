package io.ssp.modules.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ObjectRef;
import io.ssp.api.v1alpha1.Phase;
import io.ssp.modules.clusters.api.CapiClusterStatus;
import org.junit.jupiter.api.Test;

class StatusCalculatorTest {

  private static GenericKubernetesResource capi(String statusYaml) {
    return Serialization.unmarshal(
        """
        apiVersion: cluster.x-k8s.io/v1beta2
        kind: Cluster
        metadata: {name: payments-dv, namespace: payments-dv}
        spec:
          topology: {version: v1.36.1}
        """
            + statusYaml,
        GenericKubernetesResource.class);
  }

  @Test
  void provisioningWhileControlPlaneIsComing() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var status =
        CapiClusterStatus.from(
            capi(
                """
                status:
                  phase: Provisioning
                  conditions:
                  - {type: InfrastructureReady, status: "True", reason: Ready}
                  - {type: ControlPlaneAvailable, status: "False", reason: NotAvailable}
                  controlPlane: {desiredReplicas: 1, readyReplicas: 0}
                  workers: {desiredReplicas: 1, readyReplicas: 0}
                """));

    StatusCalculator.fromCapi(kc, new ObjectRef("payments-dv", "payments-dv"), status);

    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Provisioning);
    assertThat(kc.getStatus().getMessage()).isEqualTo("Control plane 0/1 ready (NotAvailable)");
    assertThat(Conditions.isTrue(kc.getStatus().getConditions(), Conditions.INFRASTRUCTURE_READY))
        .isTrue();
    assertThat(Conditions.isTrue(kc.getStatus().getConditions(), Conditions.CONTROL_PLANE_READY))
        .isFalse();
    assertThat(kc.getStatus().getKubernetesVersion()).isNull();
  }

  @Test
  void registeringWhenNodesAreReady() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var status =
        CapiClusterStatus.from(
            capi(
                """
                status:
                  phase: Provisioned
                  conditions:
                  - {type: InfrastructureReady, status: "True"}
                  - {type: ControlPlaneAvailable, status: "True"}
                  - {type: WorkersAvailable, status: "True"}
                  - {type: TopologyReconciled, status: "True"}
                  - {type: RollingOut, status: "False"}
                  - {type: ControlPlaneMachinesUpToDate, status: "True"}
                  - {type: WorkerMachinesUpToDate, status: "True"}
                  controlPlane: {desiredReplicas: 1, readyReplicas: 1, availableReplicas: 1, upToDateReplicas: 1}
                  workers: {desiredReplicas: 1, readyReplicas: 1, availableReplicas: 1, upToDateReplicas: 1}
                """));

    StatusCalculator.fromCapi(kc, new ObjectRef("payments-dv", "payments-dv"), status);

    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Registering);
    assertThat(kc.getStatus().getKubernetesVersion()).isEqualTo("v1.36.1");
    assertThat(kc.getStatus().getWorkers().getReady()).isEqualTo(1);
    assertThat(Conditions.find(kc.getStatus().getConditions(), Conditions.READY))
        .get()
        .satisfies(c -> assertThat(c.getReason()).isEqualTo("Registering"));
  }

  @Test
  void waitingForAcceptanceSaysWhichPullRequestToMerge() {
    var kc = Fixtures.cluster("payments-te", "payments", "te", "v1.36.1");
    kc.getSpec().setAccepted(false);
    var status =
        CapiClusterStatus.from(
            capi(
                """
                status:
                  phase: Provisioned
                  conditions:
                  - {type: InfrastructureReady, status: "True"}
                  - {type: ControlPlaneAvailable, status: "True"}
                  - {type: WorkersAvailable, status: "True"}
                  controlPlane: {desiredReplicas: 1, readyReplicas: 1, availableReplicas: 1, upToDateReplicas: 1}
                  workers: {desiredReplicas: 1, readyReplicas: 1, availableReplicas: 1, upToDateReplicas: 1}
                """));
    StatusCalculator.fromCapi(kc, new ObjectRef("payments-te", "payments-te"), status);
    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Registering);
    assertThat(kc.getStatus().getMessage())
        .contains("waiting for acceptance")
        .contains("clusters/payments-te.yaml");
    assertThat(Conditions.find(kc.getStatus().getConditions(), Conditions.REGISTERED))
        .get()
        .satisfies(
            c -> assertThat(c.getReason()).isEqualTo(StatusCalculator.AWAITING_ACCEPTANCE));
  }

  @Test
  void deletingWinsOverEverythingElse() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var capi = capi("status: {phase: Deleting}\n");
    capi.getMetadata().setDeletionTimestamp("2026-11-23T10:00:00Z");

    StatusCalculator.fromCapi(
        kc, new ObjectRef("payments-dv", "payments-dv"), CapiClusterStatus.from(capi));

    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Deleting);
  }

  @Test
  void failedRequestKeepsReason() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    StatusCalculator.failed(kc, "InvalidRequest", "type does not exist");
    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Failed);
    assertThat(kc.getStatus().getConditions())
        .singleElement()
        .satisfies(c -> {
          assertThat(c.getType()).isEqualTo("Ready");
          assertThat(c.getReason()).isEqualTo("InvalidRequest");
        });
  }

  private static final String NODES_READY =
      """
      status:
        phase: Provisioned
        conditions:
        - {type: InfrastructureReady, status: "True"}
        - {type: ControlPlaneAvailable, status: "True"}
        - {type: WorkersAvailable, status: "True"}
        - {type: TopologyReconciled, status: "True"}
        - {type: RollingOut, status: "False"}
        - {type: ControlPlaneMachinesUpToDate, status: "True"}
        - {type: WorkerMachinesUpToDate, status: "True"}
        controlPlane: {desiredReplicas: 1, readyReplicas: 1, upToDateReplicas: 1}
        workers: {desiredReplicas: 1, readyReplicas: 1, upToDateReplicas: 1}
      """;

  private static io.ssp.modules.clusters.RegistrationStatus registration(
      boolean available, java.util.Map<String, Boolean> addOns) {
    return new io.ssp.modules.clusters.RegistrationStatus(
        true, available ? "True" : "Unknown", "", "", available, available, addOns);
  }

  @Test
  void registeringUntilOcmReportsAvailable() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    StatusCalculator.compute(
        kc,
        new ObjectRef("payments-dv", "payments-dv"),
        CapiClusterStatus.from(capi(NODES_READY)),
        registration(false, java.util.Map.of()),
        java.util.List.of());
    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Registering);
    assertThat(kc.getStatus().getMessage()).contains("waiting for the klusterlet");
  }

  @Test
  void importFailureIsReported() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    StatusCalculator.compute(
        kc,
        new ObjectRef("payments-dv", "payments-dv"),
        CapiClusterStatus.from(capi(NODES_READY)),
        new io.ssp.modules.clusters.RegistrationStatus(
            true,
            "False",
            "KubeConfigGetFailed",
            "secrets is forbidden\nmore",
            false,
            false,
            java.util.Map.of()),
        java.util.List.of());
    assertThat(kc.getStatus().getMessage())
        .isEqualTo("OCM import failed (KubeConfigGetFailed): secrets is forbidden");
  }

  @Test
  void readyOnlyWhenRequiredAddOnsAreAvailable() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var ref = new ObjectRef("payments-dv", "payments-dv");
    var capi = CapiClusterStatus.from(capi(NODES_READY));

    StatusCalculator.compute(
        kc,
        ref,
        capi,
        registration(true, java.util.Map.of("ssp-baseline", false)),
        java.util.List.of("ssp-baseline"));
    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Registering);
    assertThat(kc.getStatus().getMessage())
        .isEqualTo("Joined OCM; waiting for add-ons: ssp-baseline");
    assertThat(Conditions.isTrue(kc.getStatus().getConditions(), Conditions.REGISTERED)).isTrue();
    assertThat(Conditions.isTrue(kc.getStatus().getConditions(), Conditions.ADD_ONS_HEALTHY))
        .isFalse();

    StatusCalculator.compute(
        kc,
        ref,
        capi,
        registration(true, java.util.Map.of("ssp-baseline", true)),
        java.util.List.of("ssp-baseline"));
    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Ready);
    assertThat(Conditions.isTrue(kc.getStatus().getConditions(), Conditions.READY)).isTrue();
  }

  @Test
  void readyClusterReportsARollingUpgrade() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.4");
    var rolling =
        capi(
            """
            status:
              conditions:
              - {type: InfrastructureReady, status: "True"}
              - {type: ControlPlaneAvailable, status: "True"}
              - {type: WorkersAvailable, status: "True"}
              controlPlane: {desiredReplicas: 1, readyReplicas: 1, upToDateReplicas: 1}
              workers: {desiredReplicas: 3, readyReplicas: 3, upToDateReplicas: 1}
            """);
    StatusCalculator.compute(
        kc,
        new ObjectRef("payments-dv", "payments-dv"),
        CapiClusterStatus.from(rolling),
        registration(true, java.util.Map.of()),
        java.util.List.of());
    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Ready);
    assertThat(kc.getStatus().getMessage())
        .isEqualTo("Ready; rolling to v1.36.1 (2/4 nodes up to date)");
    assertThat(kc.getStatus().getKubernetesVersion()).isNull();
  }

  @Test
  void versionIsNotReportedUntilClusterApiHasSeenTheChange() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.4");
    var justChanged = capi(NODES_READY);
    justChanged.getMetadata().setGeneration(5L);
    // status.observedGeneration is missing: Cluster API has not reconciled generation 5 yet, so the
    // replica counts still describe the old version.
    StatusCalculator.compute(
        kc,
        new ObjectRef("payments-dv", "payments-dv"),
        CapiClusterStatus.from(justChanged),
        registration(true, java.util.Map.of()),
        java.util.List.of());
    assertThat(kc.getStatus().getKubernetesVersion()).isNull();
    assertThat(kc.getStatus().getMessage()).startsWith("Ready; rolling to v1.36.1");
  }

  private static GenericKubernetesResource machine(String name, String kubelet) {
    return Serialization.unmarshal(
        """
        apiVersion: cluster.x-k8s.io/v1beta2
        kind: Machine
        metadata: {name: %s, namespace: payments-dv}
        status: {nodeInfo: {kubeletVersion: %s}}
        """
            .formatted(name, kubelet),
        GenericKubernetesResource.class);
  }

  @Test
  void runningVersionIsTheLowestNodeVersionDuringAnUpgrade() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.4");
    var cluster =
        Serialization.unmarshal(
            """
            apiVersion: cluster.x-k8s.io/v1beta2
            kind: Cluster
            metadata: {name: payments-dv, namespace: payments-dv, generation: 2}
            spec:
              topology: {version: v1.36.4}
            status:
              observedGeneration: 2
              conditions:
              - {type: InfrastructureReady, status: "True"}
              - {type: ControlPlaneAvailable, status: "True"}
              - {type: WorkersAvailable, status: "True"}
              - {type: TopologyReconciled, status: "True"}
              - {type: RollingOut, status: "False"}
              - {type: ControlPlaneMachinesUpToDate, status: "True"}
              - {type: WorkerMachinesUpToDate, status: "True"}
              controlPlane: {desiredReplicas: 1, readyReplicas: 1, upToDateReplicas: 1}
              workers: {desiredReplicas: 1, readyReplicas: 1, upToDateReplicas: 1}
            """,
            GenericKubernetesResource.class);
    var machines = java.util.List.of(machine("cp-new", "v1.36.4"), machine("md-old", "v1.36.1"));

    StatusCalculator.compute(
        kc,
        new ObjectRef("payments-dv", "payments-dv"),
        CapiClusterStatus.from(cluster, machines),
        registration(true, java.util.Map.of()),
        java.util.List.of());

    assertThat(kc.getStatus().getKubernetesVersion()).isEqualTo("v1.36.1");
    assertThat(kc.getStatus().getMessage())
        .isEqualTo("Ready; rolling to v1.36.4 (1/2 nodes on it)");

    var done = java.util.List.of(machine("cp-new", "v1.36.4"), machine("md-new", "v1.36.4"));
    StatusCalculator.compute(
        kc,
        new ObjectRef("payments-dv", "payments-dv"),
        CapiClusterStatus.from(cluster, done),
        registration(true, java.util.Map.of()),
        java.util.List.of());
    assertThat(kc.getStatus().getKubernetesVersion()).isEqualTo("v1.36.4");
    assertThat(kc.getStatus().getMessage()).isEqualTo("Ready");
  }

  @Test
  void saysWhenClusterApiCannotCheckTheControlPlane() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var status =
        CapiClusterStatus.from(
            capi(
                """
                status:
                  conditions:
                  - {type: InfrastructureReady, status: "True"}
                  - {type: ControlPlaneAvailable, status: "Unknown", reason: InspectionFailed}
                  controlPlane: {desiredReplicas: 1, readyReplicas: 1}
                  workers: {desiredReplicas: 1, readyReplicas: 1}
                """));
    StatusCalculator.fromCapi(kc, new ObjectRef("payments-dv", "payments-dv"), status);
    assertThat(kc.getStatus().getMessage())
        .isEqualTo("Control plane 1/1 ready, but Cluster API cannot check it (InspectionFailed)");
  }
}
