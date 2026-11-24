package io.ssp.modules.alerts;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.modules.alerts.api.AlertingPolicy;
import jakarta.enterprise.event.Observes;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * The alerts module's migration (migration/api-changes.md): every environment whose v1beta1 {@code
 * spec.alerting} is kept in the stash gets an {@link AlertingPolicy} with the same switches. The
 * platform repository is updated by {@code tools/migrate/v1beta2.py} in a pull request.
 */
public class PolicyMigration {
  private static final Logger LOG = Logger.getLogger(PolicyMigration.class);

  void onStart(@Observes StartupEvent ev, KubernetesClient client) {
    try {
      for (Environment env : client.resources(Environment.class).list().getItems()) {
        var stashed = Policies.stashed(env);
        if (!stashed.has("alerting")) {
          continue;
        }
        String name = env.getMetadata().getName();
        if (client.resources(AlertingPolicy.class).withName(name).get() != null) {
          continue;
        }
        AlertingPolicy p = new AlertingPolicy();
        p.setMetadata(
            new ObjectMetaBuilder()
                .withName(name)
                .withLabels(Map.of("ssp.io/migrated-from", "environment"))
                .build());
        AlertingPolicy.Spec spec = new AlertingPolicy.Spec();
        spec.targetRef = new AlertingPolicy.TargetRef();
        spec.targetRef.name = name;
        var a = stashed.get("alerting");
        spec.rules = a.has("rules") ? a.get("rules").asBoolean() : null;
        spec.incidents = a.has("incidents") ? a.get("incidents").asBoolean() : null;
        p.setSpec(spec);
        client.resource(p).create();
        LOG.infof("alerting policy %s created from the environment's v1beta1 fields", name);
      }
    } catch (RuntimeException e) {
      LOG.warnf("alerting policy migration skipped: %s", e.getMessage());
    }
  }
}
