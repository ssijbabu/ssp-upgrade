package io.ssp.modules.alerts;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.RenderHookServer;
import jakarta.ws.rs.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * PostRender (ADR-013 contract 6): alert rules are evaluated by the stack's Prometheus, not on the
 * clusters. The hook takes the {@code PrometheusRule} objects the {@code alert-rules} trait
 * rendered out of what is delivered and keeps them on the hub ({@link AlertRules#apply}), when the
 * environment's alerting policy evaluates rules.
 */
@Path("/render/v1")
public class AlertHook extends RenderHookServer {
  static final String RULE_KIND = "PrometheusRule";

  private final KubernetesClient client;

  public AlertHook(KubernetesClient client) {
    this.client = client;
  }

  @Override
  protected Hooks.Response postRender(Hooks.Request request) {
    List<ObjectNode> rules = new ArrayList<>();
    List<ObjectNode> rest = new ArrayList<>();
    for (ObjectNode m : request.manifests) {
      (RULE_KIND.equals(m.path("kind").asText()) ? rules : rest).add(m);
    }
    ReleaseBinding b =
        Serialization.jsonMapper().convertValue(request.binding, ReleaseBinding.class);
    boolean on = Policies.forEnvironment(client, request.environment).rulesOn();
    AlertRules.apply(client, b, on ? rules : List.of());
    Hooks.Response r = new Hooks.Response();
    if (!rules.isEmpty()) {
      r.manifests = rest;
    }
    var status = Serialization.jsonMapper().createObjectNode();
    status.put("rules", on ? rules.size() : 0);
    status.put("evaluated", on);
    r.status = status;
    return r;
  }
}
