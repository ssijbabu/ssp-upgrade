package io.ssp.modules.clusters.api;


import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.*;
import org.junit.jupiter.api.Test;

class SerializationTest {

  @Test
  void clusterTypeReadsProviderInLowerCase() {
    String yaml =
        """
        apiVersion: clusters.ssp.io/v1beta2
        kind: ClusterType
        metadata:
          name: local-small
        spec:
          provider: local
          clusterClass: {name: ssp-docker, namespace: ssp-cluster-classes}
          kubernetesVersions: [v1.36.1]
          sizes:
            small: {controlPlane: 1, workers: 1}
          environments: [dv, te]
          variables:
          - name: podSecurityStandard
            value: {enabled: true}
        """;
    ClusterType type = Serialization.unmarshal(yaml, ClusterType.class);

    assertThat(type.getSpec().getProvider()).isEqualTo(Provider.LOCAL);
    assertThat(type.getSpec().getClusterClass())
        .isEqualTo(new ObjectRef("ssp-docker", "ssp-cluster-classes"));
    assertThat(type.getSpec().getSizes().get("small").getWorkers()).isEqualTo(1);
    assertThat(type.getSpec().getStacks()).containsExactly("np");
    assertThat(type.getSpec().getVariables().getFirst().getValue().get("enabled").asBoolean())
        .isTrue();
    assertThat(Serialization.asYaml(type)).contains("provider: \"local\"");
  }

  @Test
  void kubernetesClusterDefaultsStackAndSize() {
    String yaml =
        """
        apiVersion: clusters.ssp.io/v1beta2
        kind: KubernetesCluster
        metadata:
          name: payments-dv
        spec:
          type: local-small
          team: payments
          environment: dv
          version: v1.36.1
        """;
    KubernetesCluster cluster = Serialization.unmarshal(yaml, KubernetesCluster.class);

    assertThat(cluster.getSpec().getStack()).isEqualTo("np");
    assertThat(cluster.getSpec().getSize()).isEqualTo("small");
    assertThat(cluster.getMetadata().getNamespace()).isNull();
  }

  @Test
  void conditionKeepsTransitionTimeWhenStatusIsUnchanged() {
    var status = new KubernetesClusterStatus();
    Conditions.set(status.getConditions(), Conditions.READY, Conditions.FALSE, "Waiting", "a", 1L);
    String first = status.getConditions().getFirst().getLastTransitionTime();

    Conditions.set(status.getConditions(), Conditions.READY, Conditions.FALSE, "Waiting", "b", 2L);

    assertThat(status.getConditions()).hasSize(1);
    assertThat(status.getConditions().getFirst().getLastTransitionTime()).isEqualTo(first);
    assertThat(status.getConditions().getFirst().getMessage()).isEqualTo("b");
  }
}
