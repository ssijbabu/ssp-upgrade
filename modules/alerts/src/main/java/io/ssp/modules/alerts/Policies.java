package io.ssp.modules.alerts;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.modules.alerts.api.AlertingPolicy;

/**
 * The alerting policy of an environment: its AlertingPolicy, or the v1beta1 fields kept in the
 * stash.
 */
public final class Policies {
  private Policies() {}

  static final String STASH = "ssp.io/v1beta1-fields";

  public static AlertingPolicy.Spec forEnvironment(KubernetesClient client, String environment) {
    AlertingPolicy p =
        io.ssp.sdk.Policies.forTarget(
            client,
            AlertingPolicy.class,
            x ->
                x.getSpec() == null || x.getSpec().targetRef == null
                    ? null
                    : new io.ssp.sdk.Policies.TargetRef(
                        x.getSpec().targetRef.group,
                        x.getSpec().targetRef.kind,
                        x.getSpec().targetRef.name),
            "Environment",
            environment);
    if (p != null) {
      return p.getSpec();
    }
    Environment env = client.resources(Environment.class).withName(environment).get();
    AlertingPolicy.Spec legacy = new AlertingPolicy.Spec();
    JsonNode stashed = stashed(env);
    if (stashed.has("alerting")) {
      JsonNode a = stashed.get("alerting");
      legacy.rules = a.has("rules") ? a.get("rules").asBoolean() : null;
      legacy.incidents = a.has("incidents") ? a.get("incidents").asBoolean() : null;
    }
    return legacy;
  }

  static JsonNode stashed(Environment env) {
    if (env == null
        || env.getMetadata().getAnnotations() == null
        || !env.getMetadata().getAnnotations().containsKey(STASH)) {
      return Serialization.jsonMapper().createObjectNode();
    }
    try {
      return Serialization.jsonMapper().readTree(env.getMetadata().getAnnotations().get(STASH));
    } catch (java.io.IOException e) {
      return Serialization.jsonMapper().createObjectNode();
    }
  }
}
