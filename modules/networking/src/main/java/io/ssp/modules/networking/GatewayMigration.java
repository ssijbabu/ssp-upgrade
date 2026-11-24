package io.ssp.modules.networking;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.modules.networking.api.EnvironmentGateway;
import jakarta.enterprise.event.Observes;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * The networking module's migration (migration/api-changes.md): every environment whose v1beta1
 * {@code spec.gateway and internalGateway} is kept in the stash gets an {@link EnvironmentGateway}
 * with the same switches. The platform repository is updated by {@code tools/migrate/v1beta2.py} in
 * a pull request.
 */
public class GatewayMigration {
  private static final Logger LOG = Logger.getLogger(GatewayMigration.class);

  void onStart(@Observes StartupEvent ev, KubernetesClient client) {
    try {
      for (Environment env : client.resources(Environment.class).list().getItems()) {
        var stashed = stashed(env);
        if (!stashed.has("gateway") && !stashed.has("internalGateway")) {
          continue;
        }
        String name = env.getMetadata().getName();
        if (client.resources(EnvironmentGateway.class).withName(name).get() != null) {
          continue;
        }
        EnvironmentGateway p = new EnvironmentGateway();
        p.setMetadata(
            new ObjectMetaBuilder()
                .withName(name)
                .withLabels(Map.of("ssp.io/migrated-from", "environment"))
                .build());
        EnvironmentGateway.Spec spec = new EnvironmentGateway.Spec();
        spec.targetRef = new EnvironmentGateway.TargetRef();
        spec.targetRef.name = name;
        var m = io.fabric8.kubernetes.client.utils.Serialization.jsonMapper();
        spec.gateway =
            stashed.has("gateway")
                ? m.convertValue(stashed.get("gateway"), Sections.Gateway.class)
                : null;
        spec.internalGateway =
            stashed.has("internalGateway")
                ? m.convertValue(stashed.get("internalGateway"), Sections.Gateway.class)
                : null;
        p.setSpec(spec);
        client.resource(p).create();
        LOG.infof("gateway policy %s created from the environment's v1beta1 fields", name);
      }
    } catch (RuntimeException e) {
      LOG.warnf("gateway policy migration skipped: %s", e.getMessage());
    }
  }

  static com.fasterxml.jackson.databind.JsonNode stashed(Environment env) {
    var m = io.fabric8.kubernetes.client.utils.Serialization.jsonMapper();
    var ann = env.getMetadata().getAnnotations();
    if (ann == null || !ann.containsKey("ssp.io/v1beta1-fields")) {
      return m.createObjectNode();
    }
    try {
      return m.readTree(ann.get("ssp.io/v1beta1-fields"));
    } catch (java.io.IOException e) {
      return m.createObjectNode();
    }
  }
}
