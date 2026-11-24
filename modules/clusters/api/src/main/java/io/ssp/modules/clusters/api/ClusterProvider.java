package io.ssp.modules.clusters.api;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.Provider;
import java.util.List;

/**
 * Creates clusters for one {@link Provider}. Implementations render the Cluster API objects for a
 * cluster; the reconciler applies them and reads status back with {@link CapiClusterStatus}.
 */
public interface ClusterProvider {

  Provider provider();

  /**
   * Objects to apply, in order, for the cluster: for example ConfigMaps, a ClusterResourceSet and
   * the Cluster API {@code Cluster}. All are namespaced in {@code namespace}.
   *
   * @param sources objects the rendering copies from, such as the ConfigMaps a {@code ClusterType}
   *     lists in {@code clusterResources}
   */
  List<HasMetadata> render(
      KubernetesCluster cluster, ClusterType type, String namespace, List<HasMetadata> sources);

  /**
   * True when the provider's Cluster API objects live outside the hub (VKS: on the vSphere
   * Supervisor). The reconciler then applies and reads them there.
   */
  default boolean remote() {
    return false;
  }

  /** Namespace of the Cluster API objects: the hub namespace, or one on a remote API. */
  default String targetNamespace(KubernetesCluster cluster, ClusterType type, String hubNamespace) {
    return hubNamespace;
  }

  /** Names of the objects {@link #render} copies, looked up in the ClusterClass namespace. */
  default List<String> sourceConfigMaps(ClusterType type) {
    return List.of();
  }

  /** The Cluster API {@code Cluster} in the rendered objects. */
  static GenericKubernetesResource capiCluster(List<HasMetadata> rendered) {
    return rendered.stream()
        .filter(o -> o instanceof GenericKubernetesResource)
        .map(GenericKubernetesResource.class::cast)
        .filter(o -> CapiObjects.CLUSTER_KIND.equals(o.getKind()))
        .findFirst()
        .orElseThrow();
  }

  /** No provider module is registered for the cluster type's provider. */
  class UnsupportedProviderException extends RuntimeException {
    public UnsupportedProviderException(Provider provider) {
      super(
          "no provider module serves provider "
              + provider.value()
              + " on this hub (enable clusters-"
              + provider.value()
              + ")");
    }
  }
}
