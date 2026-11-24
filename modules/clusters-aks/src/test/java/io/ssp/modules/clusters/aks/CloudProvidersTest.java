package io.ssp.modules.clusters.aks;

import io.ssp.modules.clusters.api.ClusterProvider;
import io.ssp.modules.clusters.vks.VksProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.ClusterTypeSpec;
import io.ssp.modules.clusters.api.Provider;
import io.ssp.core.Fixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CloudProvidersTest {

  @SuppressWarnings("unchecked")
  static Map<String, Object> topology(GenericKubernetesResource capi) {
    return (Map<String, Object>)
        ((Map<String, Object>) capi.getAdditionalProperties().get("spec")).get("topology");
  }

  static ClusterType type(Provider provider) {
    ClusterType t = Fixtures.localSmall();
    t.getSpec().setProvider(provider);
    return t;
  }

  @Test
  @SuppressWarnings("unchecked")
  void aksClustersAreOneMachinePoolWithWorkloadIdentityAlwaysOn() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    kc.getSpec().setSize("medium");
    GenericKubernetesResource capi =
        ClusterProvider.capiCluster(
            new AksProvider().render(kc, type(Provider.AKS), "payments-dv", List.of()));
    Map<String, Object> topology = topology(capi);
    assertThat(topology).doesNotContainKey("controlPlane");
    var pool =
        ((List<Map<String, Object>>)
                ((Map<String, Object>) topology.get("workers")).get("machinePools"))
            .getFirst();
    assertThat(pool).containsEntry("replicas", 3).containsEntry("name", "pool0");
    assertThat((List<Map<String, Object>>) topology.get("variables"))
        .contains(
            Map.of("name", "sspWorkloadIdentity", "value", true),
            Map.of("name", "sspOidcIssuer", "value", true),
            Map.of("name", "sspClusterName", "value", "payments-dv"));
    assertThat((Map<String, Object>) capi.getAdditionalProperties().get("spec"))
        .doesNotContainKey("clusterNetwork");
  }

  @Test
  void aTypeCannotTurnWorkloadIdentityOff() {
    var t = type(Provider.AKS);
    t.getSpec()
        .getVariables()
        .add(
            new io.ssp.modules.clusters.api.ClusterVariable(
                "sspWorkloadIdentity", com.fasterxml.jackson.databind.node.BooleanNode.FALSE));
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var capi =
        ClusterProvider.capiCluster(new AksProvider().render(kc, t, "payments-dv", List.of()));
    assertThat(topology(capi).get("variables").toString())
        .contains("sspWorkloadIdentity, value=true")
        .doesNotContain("sspWorkloadIdentity, value=false");
  }

  @Test
  void vksClustersGoToTheTeamsVsphereNamespaceOnTheSupervisor() {
    var t = type(Provider.VKS);
    ClusterTypeSpec.Supervisor s = new ClusterTypeSpec.Supervisor();
    s.kubeconfigSecret = "supervisor-np";
    s.vmClass = "best-effort-medium";
    t.getSpec().setSupervisor(s);
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    VksProvider p = new VksProvider();
    assertThat(p.remote()).isTrue();
    assertThat(p.targetNamespace(kc, t, "payments-dv")).isEqualTo("payments-np");
    var capi = ClusterProvider.capiCluster(p.render(kc, t, "payments-dv", List.of()));
    assertThat(capi.getMetadata().getNamespace()).isEqualTo("payments-np");
    assertThat(topology(capi).get("variables").toString())
        .contains("vmClass, value=best-effort-medium");
  }

  @Test
  void vksNeedsSupervisorAccess() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    assertThatThrownBy(
            () -> new VksProvider().render(kc, type(Provider.VKS), "payments-dv", List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("spec.supervisor.kubeconfigSecret");
  }
}
