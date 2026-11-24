package io.ssp.modules.resources;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.modules.resources.api.ClusterResourceType;
import io.ssp.modules.resources.api.Resource;
import io.ssp.sdk.GroupMigration;
import jakarta.enterprise.event.Observes;

/** Resource types and resources move from ssp.io to resources.ssp.io (migration/api-changes.md). */
public class Migration {
  void onStart(@Observes StartupEvent ev, KubernetesClient client) {
    GroupMigration.copy(
        client,
        "ssp.io/v1beta1",
        "ClusterResourceType",
        ClusterResourceType.class,
        "resources.ssp.io/v1beta2");
    GroupMigration.copy(
        client, "ssp.io/v1beta1", "Resource", Resource.class, "resources.ssp.io/v1beta2");
  }
}
