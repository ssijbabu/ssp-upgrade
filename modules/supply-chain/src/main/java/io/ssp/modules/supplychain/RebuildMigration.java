package io.ssp.modules.supplychain;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.quarkus.runtime.StartupEvent;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.modules.supplychain.api.RebuildPolicy;
import jakarta.enterprise.event.Observes;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * Environments with {@code rebuild: true} in v1beta1 get a {@link RebuildPolicy}
 * (migration/api-changes.md).
 */
public class RebuildMigration {
  private static final Logger LOG = Logger.getLogger(RebuildMigration.class);

  void onStart(@Observes StartupEvent ev, KubernetesClient client) {
    try {
      for (Environment env : client.resources(Environment.class).list().getItems()) {
        var ann = env.getMetadata().getAnnotations();
        if (ann == null || !ann.containsKey("ssp.io/v1beta1-fields")) {
          continue;
        }
        var stashed = Serialization.jsonMapper().readTree(ann.get("ssp.io/v1beta1-fields"));
        if (!stashed.path("rebuild").asBoolean(false)) {
          continue;
        }
        String name = env.getMetadata().getName();
        if (client.resources(RebuildPolicy.class).withName(name).get() != null) {
          continue;
        }
        RebuildPolicy p = new RebuildPolicy();
        p.setMetadata(
            new ObjectMetaBuilder()
                .withName(name)
                .withLabels(Map.of("ssp.io/migrated-from", "environment"))
                .build());
        RebuildPolicy.Spec spec = new RebuildPolicy.Spec();
        spec.targetRef = new RebuildPolicy.TargetRef();
        spec.targetRef.name = name;
        p.setSpec(spec);
        client.resource(p).create();
        LOG.infof("rebuild policy %s created from the environment's v1beta1 fields", name);
      }
    } catch (java.io.IOException | RuntimeException e) {
      LOG.warnf("rebuild policy migration skipped: %s", e.getMessage());
    }
  }
}
