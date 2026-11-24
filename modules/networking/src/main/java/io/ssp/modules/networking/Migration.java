package io.ssp.modules.networking;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.modules.networking.api.ClusterEndpointType;
import io.ssp.sdk.GroupMigration;
import jakarta.enterprise.event.Observes;

/** Endpoint types move from ssp.io to networking.ssp.io (migration/api-changes.md). */
public class Migration {
  void onStart(@Observes StartupEvent ev, KubernetesClient client) {
    GroupMigration.copy(
        client,
        "ssp.io/v1beta1",
        "ClusterEndpointType",
        ClusterEndpointType.class,
        "networking.ssp.io/v1beta2");
  }
}
