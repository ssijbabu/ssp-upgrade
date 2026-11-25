package io.ssp.modules.delivery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.template.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Canary releases (plan week 18): a second release runs beside the main one, under its own name
 * ({@code <component>-canary}: its own Deployment, Service and network policies), and the main
 * release's gateway routes send {@code weight} percent of their traffic to it. Traffic inside the
 * cluster (project, namespace) goes to the main release only.
 */
public final class Canary {

  static final Set<String> ROUTES = Set.of("HTTPRoute", "GRPCRoute", "TCPRoute", "UDPRoute");

  private Canary() {}

  static final String COMPONENT_LABEL = "ssp.io/component";

  /** The canary's name for a component. */
  public static String name(String component) {
    return component + "-canary";
  }

  /**
   * The main objects with weighted routes, followed by the canary's objects without routes.
   *
   * @param weight percent of the routes' traffic to the canary, 0 to 100
   */
  public static List<ObjectNode> merge(
      List<ObjectNode> main, List<ObjectNode> canary, String component, int weight) {
    if (weight < 0 || weight > 100) {
      throw new TemplateException("canary weight must be 0 to 100, not " + weight);
    }
    String canaryName = name(component);
    List<ObjectNode> out = new ArrayList<>();
    for (ObjectNode o : main) {
      ObjectNode copy = o.deepCopy();
      if (ROUTES.contains(copy.path("kind").asText())) {
        for (JsonNode rule : copy.path("spec").path("rules")) {
          JsonNode refs = rule.path("backendRefs");
          if (!refs.isArray()) {
            continue;
          }
          ArrayNode arr = (ArrayNode) refs;
          List<ObjectNode> added = new ArrayList<>();
          for (JsonNode ref : arr) {
            if (component.equals(ref.path("name").asText())) {
              ((ObjectNode) ref).put("weight", 100 - weight);
              ObjectNode c = ref.deepCopy();
              c.put("name", canaryName);
              c.put("weight", weight);
              added.add(c);
            }
          }
          added.forEach(arr::add);
        }
      }
      out.add(copy);
    }
    for (ObjectNode o : canary) {
      if (!ROUTES.contains(o.path("kind").asText())) {
        out.add(o);
      }
    }
    // What lets traffic reach the component's pods (the gateway's NetworkPolicies, rendered by the
    // endpoint types for the main component only) must let it reach the canary's pods too.
    for (ObjectNode o : main) {
      if ("NetworkPolicy".equals(o.path("kind").asText())
          && component.equals(
              o.at("/spec/podSelector/matchLabels").path(COMPONENT_LABEL).asText(null))) {
        ObjectNode copy = o.deepCopy();
        ObjectNode meta = (ObjectNode) copy.get("metadata");
        String name = meta.path("name").asText();
        meta.put(
            "name",
            name.startsWith(component + "-")
                ? canaryName + name.substring(component.length())
                : name + "-canary");
        ((ObjectNode) copy.at("/spec/podSelector/matchLabels")).put(COMPONENT_LABEL, canaryName);
        out.add(copy);
      }
    }
    return out;
  }
}
