package io.ssp.modules.clusters.local;

import io.ssp.modules.clusters.api.ClusterProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.ssp.core.Fixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LocalProviderTest {

  private final LocalProvider provider = new LocalProvider();

  @Test
  void rendersConfigMapThenResourceSetThenCluster() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    List<HasMetadata> out =
        provider.render(kc, Fixtures.localSmall(), "payments-dv", List.of(Fixtures.kindnet()));

    assertThat(out)
        .extracting(HasMetadata::getKind)
        .containsExactly("ConfigMap", "ClusterResourceSet", "Cluster");
    assertThat(out)
        .allSatisfy(o -> {
          assertThat(o.getMetadata().getNamespace()).isEqualTo("payments-dv");
          assertThat(o.getMetadata().getLabels())
              .containsEntry("ssp.io/cluster", "payments-dv")
              .containsEntry("ssp.io/team", "payments")
              .containsEntry("ssp.io/managed", "true");
        });
    assertThat(((ConfigMap) out.get(0)).getData()).containsKey("kindnet.yaml");
  }

  @Test
  @SuppressWarnings("unchecked")
  void clusterUsesTypeTopologyAndSize() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    kc.getSpec().setSize("medium");
    GenericKubernetesResource capi =
        ClusterProvider.capiCluster(
            provider.render(kc, Fixtures.localSmall(), "payments-dv", List.of()));

    assertThat(capi.getApiVersion()).isEqualTo("cluster.x-k8s.io/v1beta2");
    Map<String, Object> topology =
        (Map<String, Object>)
            ((Map<String, Object>) capi.getAdditionalProperties().get("spec")).get("topology");
    assertThat(topology.get("classRef"))
        .isEqualTo(Map.of("name", "ssp-docker", "namespace", "ssp-cluster-classes"));
    assertThat(topology.get("version")).isEqualTo("v1.36.1");
    assertThat(topology.get("controlPlane")).isEqualTo(Map.of("replicas", 1));
    var md =
        ((List<Map<String, Object>>)
                ((Map<String, Object>) topology.get("workers")).get("machineDeployments"))
            .getFirst();
    assertThat(md).containsEntry("class", "default-worker").containsEntry("replicas", 3);
    assertThat((List<Object>) topology.get("variables")).hasSize(1);
  }

  @Test
  void noResourceSetWithoutClusterResources() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    assertThat(provider.render(kc, Fixtures.localSmall(), "payments-dv", List.of()))
        .extracting(HasMetadata::getKind)
        .containsExactly("Cluster");
  }

  @Test
  void unknownSizeIsRefused() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    kc.getSpec().setSize("huge");
    assertThatThrownBy(() -> provider.render(kc, Fixtures.localSmall(), "payments-dv", List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("size huge");
  }
}
