package io.ssp.modules.clusters.local;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import java.util.Map;

/** Test objects shared by the controller tests. */
public final class Fixtures {

  public static final String CLASS_NAMESPACE = "ssp-cluster-classes";

  private Fixtures() {}

  public static ClusterType localSmall() {
    return Serialization.unmarshal(
        """
        apiVersion: clusters.ssp.io/v1beta2
        kind: ClusterType
        metadata:
          name: local-small
        spec:
          provider: local
          clusterClass: {name: ssp-docker, namespace: ssp-cluster-classes}
          kubernetesVersions: [v1.36.1, v1.36.4]
          sizes:
            small: {controlPlane: 1, workers: 1}
            medium: {controlPlane: 1, workers: 3}
          environments: [dv, te]
          clusterResources: [kindnet]
          variables:
          - name: imageRepository
            value: ""
        """,
        ClusterType.class);
  }

  public static KubernetesCluster cluster(String name, String team, String env, String version) {
    KubernetesCluster kc = new KubernetesCluster();
    kc.setSpec(new io.ssp.modules.clusters.api.KubernetesClusterSpec());
    kc.setMetadata(new ObjectMetaBuilder().withName(name).withGeneration(1L).build());
    kc.getSpec().setType("local-small");
    kc.getSpec().setTeam(team);
    kc.getSpec().setEnvironment(env);
    kc.getSpec().setVersion(version);
    return kc;
  }

  public static ConfigMap kindnet() {
    return new ConfigMapBuilder()
        .withNewMetadata()
        .withName("kindnet")
        .withNamespace(CLASS_NAMESPACE)
        .endMetadata()
        .withData(Map.of("kindnet.yaml", "kind: DaemonSet"))
        .build();
  }
}
