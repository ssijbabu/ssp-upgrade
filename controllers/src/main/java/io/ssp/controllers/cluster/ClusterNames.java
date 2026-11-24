package io.ssp.controllers.cluster;

import io.ssp.api.v1alpha1.KubernetesCluster;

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
