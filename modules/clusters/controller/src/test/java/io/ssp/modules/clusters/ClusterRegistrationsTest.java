package io.ssp.modules.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.rbac.Role;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.sdk.ApplicationPlacements;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClusterRegistrationsTest {

  @Test
  void clusterSetsFollowTeamSharedAndPlatform() {
    assertThat(
            ClusterRegistrations.clusterSet(
                Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1")))
        .isEqualTo("team-payments");
    assertThat(
            ClusterRegistrations.clusterSet(
                Fixtures.cluster("shared-te", "shared", "te", "v1.36.1")))
        .isEqualTo("shared-te");
    assertThat(
            ClusterRegistrations.clusterSet(
                Fixtures.cluster("np-build", "platform", "dv", "v1.36.1")))
        .isEqualTo("platform-np");
  }

  @Test
  void managedClusterIsAcceptedAndLabelled() {
    GenericKubernetesResource mc =
        ClusterRegistrations.managedCluster(
            Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1"));
    assertThat(mc.getMetadata().getName()).isEqualTo("payments-dv");
    assertThat(mc.getMetadata().getNamespace()).isNull();
    assertThat(mc.getMetadata().getLabels())
        .containsEntry("cluster.open-cluster-management.io/clusterset", "team-payments")
        .containsEntry("ssp.io/managed", "true")
        .containsEntry("ssp.io/environment", "dv");
    assertThat(mc.getAdditionalProperties().get("spec"))
        .isEqualTo(Map.of("hubAcceptsClient", true));
  }

  @Test
  void aClusterWaitingForAcceptanceIsNotAcceptedAndOcmMayNotAcceptIt() {
    var kc = Fixtures.cluster("payments-te", "payments", "te", "v1.36.1");
    kc.getMetadata().setCreationTimestamp("2026-11-26T18:00:00Z");
    kc.getSpec().setAccepted(false);
    GenericKubernetesResource mc = ClusterRegistrations.managedCluster(kc);
    assertThat(mc.getAdditionalProperties().get("spec"))
        .isEqualTo(Map.of("hubAcceptsClient", false));
    assertThat(mc.getMetadata().getAnnotations())
        .containsKey(ClusterRegistrations.AUTO_ACCEPTED_ANNOTATION);
  }

  @Test
  void anAcceptedClusterIsAccepted() {
    var kc = Fixtures.cluster("payments-te", "payments", "te", "v1.36.1");
    kc.getSpec().setAccepted(true);
    GenericKubernetesResource mc = ClusterRegistrations.managedCluster(kc);
    assertThat(mc.getAdditionalProperties().get("spec"))
        .isEqualTo(Map.of("hubAcceptsClient", true));
    assertThat(mc.getMetadata().getAnnotations())
        .containsKey(ClusterRegistrations.AUTO_ACCEPTED_ANNOTATION);
  }

  @Test
  void clustersFromBeforeAcceptanceStayAcceptedAndLeftToOcm() {
    GenericKubernetesResource mc =
        ClusterRegistrations.managedCluster(
            Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1"));
    assertThat(mc.getMetadata().getAnnotations()).isNullOrEmpty();
  }

  @Test
  void importerMayReadOnlyTheOneKubeconfigSecret() {
    var objects =
        ClusterRegistrations.importerAccess(
            Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1"), "payments-dv");
    Role role = (Role) objects.get(0);
    RoleBinding binding = (RoleBinding) objects.get(1);
    assertThat(role.getRules())
        .singleElement()
        .satisfies(rule -> {
          assertThat(rule.getResources()).containsExactly("secrets");
          assertThat(rule.getResourceNames()).containsExactly("payments-dv-kubeconfig");
          assertThat(rule.getVerbs()).containsExactly("get");
        });
    assertThat(binding.getSubjects())
        .singleElement()
        .satisfies(subject -> {
          assertThat(subject.getName()).isEqualTo("registration-controller-sa");
          assertThat(subject.getNamespace()).isEqualTo("open-cluster-management-hub");
        });
  }

  @Test
  void placementDecisionSelectsByClusterName() {
    var decision =
        Serialization.unmarshal(
            """
            apiVersion: cluster.open-cluster-management.io/v1beta1
            kind: PlacementDecision
            metadata: {name: web-decision-1, namespace: app-checkout}
            status:
              decisions:
                - {clusterName: payments-dv, reason: ""}
            """,
            GenericKubernetesResource.class);
    assertThat(ApplicationPlacements.selects(decision, "payments-dv")).isTrue();
    assertThat(ApplicationPlacements.selects(decision, "payments-te")).isFalse();
  }

  @Test
  void registrationStatusReadsConditionsAndAddOns() {
    var mc =
        Serialization.unmarshal(
            """
            apiVersion: cluster.open-cluster-management.io/v1
            kind: ManagedCluster
            metadata: {name: payments-dv}
            status:
              conditions:
                - {type: ManagedClusterImportSucceeded, status: "True", reason: ImportSucceeded}
                - {type: ManagedClusterJoined, status: "True"}
                - {type: ManagedClusterConditionAvailable, status: "True"}
            """,
            GenericKubernetesResource.class);
    var addOn =
        Serialization.unmarshal(
            """
            apiVersion: addon.open-cluster-management.io/v1alpha1
            kind: ManagedClusterAddOn
            metadata: {name: ssp-baseline, namespace: payments-dv}
            status:
              conditions:
                - {type: Available, status: "False"}
            """,
            GenericKubernetesResource.class);
    RegistrationStatus status = RegistrationStatus.from(mc, List.of(addOn));
    assertThat(status.available()).isTrue();
    assertThat(status.joined()).isTrue();
    assertThat(status.unhealthyAddOns(List.of("ssp-baseline", "telemetry")))
        .containsExactly("ssp-baseline", "telemetry");
  }
}
