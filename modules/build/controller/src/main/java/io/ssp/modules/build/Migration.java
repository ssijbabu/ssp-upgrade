package io.ssp.modules.build;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildTemplate;
import io.ssp.sdk.GroupMigration;
import jakarta.enterprise.event.Observes;

/** Build templates and runs move from ssp.io to build.ssp.io (migration/api-changes.md). */
public class Migration {
  void onStart(@Observes StartupEvent ev, KubernetesClient client) {
    GroupMigration.copy(
        client, "ssp.io/v1beta1", "BuildTemplate", BuildTemplate.class, "build.ssp.io/v1beta2");
    GroupMigration.copy(
        client, "ssp.io/v1beta1", "BuildRun", BuildRun.class, "build.ssp.io/v1beta2");
  }
}
