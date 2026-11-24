package io.ssp.modules.clusters.local;

import io.ssp.modules.clusters.api.CapiObjects;
import io.ssp.modules.clusters.api.ClusterProvider;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.Provider;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.List;

/**
 * Local clusters through the Cluster API Docker provider (CAPD). The ClusterClass does the work;
 * this provider adds the cluster resources (the CNI) that local clusters need, through a
 * ClusterResourceSet.
 */
@ApplicationScoped
public class LocalProvider implements ClusterProvider {

  @Override
  public Provider provider() {
    return Provider.LOCAL;
  }

  @Override
  public List<String> sourceConfigMaps(ClusterType type) {
    return type.getSpec().getClusterResources();
  }

  @Override
  public List<HasMetadata> render(
      KubernetesCluster cluster, ClusterType type, String namespace, List<HasMetadata> sources) {
    List<HasMetadata> out = new ArrayList<>();
    List<String> configMaps = new ArrayList<>();
    for (HasMetadata source : sources) {
      if (source instanceof ConfigMap cm) {
        out.add(CapiObjects.copyConfigMap(cluster, cm, namespace));
        configMaps.add(cm.getMetadata().getName());
      }
    }
    if (!configMaps.isEmpty()) {
      out.add(CapiObjects.clusterResourceSet(cluster, namespace, configMaps));
    }
    out.add(CapiObjects.cluster(cluster, type, namespace));
    return out;
  }
}
