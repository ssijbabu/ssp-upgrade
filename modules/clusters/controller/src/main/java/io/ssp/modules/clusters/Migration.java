package io.ssp.modules.clusters;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.sdk.GroupMigration;
import jakarta.enterprise.event.Observes;

/** Cluster types and requests move from ssp.io to clusters.ssp.io (migration/api-changes.md). */
public class Migration {
  void onStart(@Observes StartupEvent ev, KubernetesClient client) {
    GroupMigration.copy(
        client, "ssp.io/v1beta1", "ClusterType", ClusterType.class, "clusters.ssp.io/v1beta2");
    GroupMigration.copy(
        client,
        "ssp.io/v1beta1",
        "KubernetesCluster",
        KubernetesCluster.class,
        "clusters.ssp.io/v1beta2");
  }
}
