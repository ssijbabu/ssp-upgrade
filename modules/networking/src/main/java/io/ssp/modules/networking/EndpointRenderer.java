package io.ssp.modules.networking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.api.v1alpha1.WorkloadSpec;
import io.ssp.modules.networking.api.ClusterEndpointTypeSpec;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import io.ssp.template.ResourceRenderer;
import io.ssp.template.TemplateEngine;
import io.ssp.template.TemplateException;
import io.ssp.template.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exposure of a workload's endpoints (plan week 17, moved out of core's renderer by ADR-010): each
 * endpoint, for each of its visibilities (project when none), through the endpoint type frozen in
 * the release; and the address of each, for the binding's status.
 */
public final class EndpointRenderer {

  /** Everything the endpoint templates see. */
  public record Input(
      ComponentRenderer.Input component,
      Map<String, ClusterEndpointTypeSpec> endpointTypes,
      Sections.Gateway gateway,
      Sections.Gateway internalGateway) {}

  private final TemplateEngine engine = new TemplateEngine();
  private final ResourceRenderer resources = new ResourceRenderer(engine);

  /** The endpoint type an endpoint of this protocol uses. */
  public static String endpointTypeName(String protocol) {
    return switch (protocol == null ? "HTTP" : protocol) {
      case "GRPC" -> "grpc";
      case "TCP" -> "tcp";
      case "UDP" -> "udp";
      default -> "http";
    };
  }

  public List<ObjectNode> render(Input in, Budget budget) {
    List<ObjectNode> out = new ArrayList<>();
    WorkloadSpec w = in.component().workload();
    if (in.endpointTypes() == null
        || in.endpointTypes().isEmpty()
        || w == null
        || w.endpoints == null) {
      return out;
    }
    Map<String, JsonNode> vars = vars(in);
    for (var e : w.endpoints.entrySet()) {
      for (Use use : uses(in, e.getKey(), e.getValue())) {
        String label = "endpoint " + e.getKey() + " (" + use.visibility() + ")";
        Map<String, JsonNode> evars = new LinkedHashMap<>(vars);
        evars.put("endpoint", endpointVar(e.getKey(), e.getValue(), use.visibility()));
        out.addAll(resources.render(use.templates().resources, evars, budget, label));
      }
    }
    return out;
  }

  public List<Sections.Address> addresses(Input in, Budget budget) {
    List<Sections.Address> out = new ArrayList<>();
    WorkloadSpec w = in.component().workload();
    if (in.endpointTypes() == null
        || in.endpointTypes().isEmpty()
        || w == null
        || w.endpoints == null) {
      return out;
    }
    Map<String, JsonNode> vars = vars(in);
    for (var e : w.endpoints.entrySet()) {
      for (Use use : uses(in, e.getKey(), e.getValue())) {
        if (use.templates().url == null) {
          continue;
        }
        Map<String, JsonNode> evars = new LinkedHashMap<>(vars);
        evars.put("endpoint", endpointVar(e.getKey(), e.getValue(), use.visibility()));
        JsonNode url = engine.render(Values.JSON.textNode(use.templates().url), evars, budget);
        out.add(
            new Sections.Address(e.getKey(), use.visibility(), e.getValue().type, url.asText()));
      }
    }
    return out;
  }

  private static Map<String, JsonNode> vars(Input in) {
    Map<String, JsonNode> vars = new LinkedHashMap<>();
    vars.put("metadata", ComponentRenderer.metadata(in.component()));
    vars.put("workload", ComponentRenderer.workload(in.component()));
    vars.put(
        "gateway",
        Values.MAPPER.valueToTree(in.gateway() == null ? new Sections.Gateway() : in.gateway()));
    vars.put(
        "internalGateway",
        Values.MAPPER.valueToTree(
            in.internalGateway() == null ? new Sections.Gateway() : in.internalGateway()));
    return vars;
  }

  private record Use(String visibility, ClusterEndpointTypeSpec.Visibility templates) {}

  private static List<Use> uses(Input in, String name, WorkloadSpec.Endpoint ep) {
    String typeName = endpointTypeName(ep.type);
    ClusterEndpointTypeSpec type = in.endpointTypes().get(typeName);
    if (type == null) {
      throw new TemplateException(
          "endpoint " + name + ": ClusterEndpointType " + typeName + " is not in the release");
    }
    List<String> visibilities =
        ep.visibility == null || ep.visibility.isEmpty() ? List.of("project") : ep.visibility;
    List<Use> out = new ArrayList<>();
    for (String v : visibilities) {
      ClusterEndpointTypeSpec.Visibility templates = type.visibilities.get(v);
      if (templates == null) {
        throw new TemplateException(
            "endpoint " + name + ": ClusterEndpointType " + typeName + " has no visibility " + v);
      }
      out.add(new Use(v, templates));
    }
    return out;
  }

  private static ObjectNode endpointVar(String name, WorkloadSpec.Endpoint ep, String visibility) {
    ObjectNode n = Values.JSON.objectNode();
    n.put("name", name);
    n.put("type", ep.type);
    n.put("port", ep.port);
    n.put("basePath", ep.basePath == null ? "/" : ep.basePath);
    n.put("visibility", visibility);
    var callers = n.putArray("allowedCallers");
    if (ep.allowedCallers != null) {
      ep.allowedCallers.forEach(callers::add);
    }
    return n;
  }
}
