package io.ssp.modules.clusters;

import io.ssp.modules.clusters.api.KubernetesCluster;

/** Where SSP puts the objects for a cluster. */
public final class ClusterNames {

  private ClusterNames() {}

  /**
   * The cluster's namespace on the hub has the cluster's name, and so does its Cluster API {@code
   * Cluster}. OCM's {@code ClusterImporter} imports Cluster API cluster {@code <name>/<name>} for
   * {@code ManagedCluster} {@code <name>}.
   */
  public static String namespace(KubernetesCluster cluster) {
    return cluster.getMetadata().getName();
  }
}
