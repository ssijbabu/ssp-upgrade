package io.ssp.modules.identity;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.KubernetesClusterSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class IdentityObjectsTest {

  @Test
  void aClustersSpireServerIsADownstreamOfItsUpstreamAgent() {
    KubernetesCluster cluster = new KubernetesCluster();
    cluster.setMetadata(new ObjectMetaBuilder().withName("payments-dv").build());
    KubernetesClusterSpec spec = new KubernetesClusterSpec();
    spec.setTeam("payments");
    spec.setEnvironment("dv");
    spec.setStack("np");
    spec.setType("local-small");
    cluster.setSpec(spec);

    var entry = IdentityObjects.spireServerEntry(cluster, "np.ssp.internal");

    assertThat(entry.getMetadata().getName()).isEqualTo("cluster-payments-dv-spire-server");
    assertThat(entry.getMetadata().getLabels()).containsEntry("ssp.io/cluster", "payments-dv");
    @SuppressWarnings("unchecked")
    Map<String, Object> s = (Map<String, Object>) entry.getAdditionalProperties().get("spec");
    assertThat(s)
        .containsEntry("spiffeID", "spiffe://np.ssp.internal/cluster/payments-dv/spire-server")
        .containsEntry(
            "parentID", "spiffe://np.ssp.internal/spire/agent/x509pop/cluster/payments-dv")
        .containsEntry("selectors", List.of("unix:uid:1000"))
        .containsEntry("downstream", true);
  }
}
