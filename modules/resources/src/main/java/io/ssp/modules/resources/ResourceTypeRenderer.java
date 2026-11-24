package io.ssp.modules.resources;

import io.ssp.template.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.modules.resources.api.ClusterResourceTypeSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders a Resource through its {@link ClusterResourceTypeSpec} (plan week 20): the objects to
 * deliver, and the outputs, plus a ConfigMap {@code <resource>-outputs} with them for the clusters.
 */
public final class ResourceTypeRenderer {

  /** The rendered objects and the outputs. */
  public record Rendered(List<ObjectNode> objects, Map<String, String> outputs) {}

  private final TemplateEngine engine;
  private final ResourceRenderer resources;

  public ResourceTypeRenderer() {
    this.engine = new TemplateEngine();
    this.resources = new ResourceRenderer(engine);
  }

  public Rendered render(
      String typeName,
      ClusterResourceTypeSpec type,
      String resource,
      String application,
      String environment,
      JsonNode parameters,
      Budget budget) {
    String label = "resource type " + typeName;
    JsonNode schema = type.parameters == null ? null : type.parameters.openAPIV3Schema;
    JsonNode filled = Schemas.withDefaults(schema, parameters);
    List<String> errors = Schemas.validate(schema, filled);
    if (!errors.isEmpty()) {
      throw new TemplateException(label + " parameters: " + String.join("; ", errors));
    }
    ObjectNode metadata = Values.JSON.objectNode();
    metadata.put("name", resource);
    metadata.put("namespace", application);
    metadata.put("applicationName", application);
    metadata.put("environmentName", environment);
    ObjectNode labels = metadata.putObject("labels");
    labels.put("ssp.io/application", application);
    labels.put("ssp.io/resource", resource);
    labels.put("ssp.io/environment", environment);
    labels.put("app.kubernetes.io/managed-by", "ssp");
    Map<String, JsonNode> vars = new LinkedHashMap<>();
    vars.put("metadata", metadata);
    vars.put("parameters", filled);
    List<ObjectNode> objects =
        new java.util.ArrayList<>(resources.render(type.resources, vars, budget, label));
    Map<String, String> outputs = new LinkedHashMap<>();
    for (var e : type.outputs.entrySet()) {
      JsonNode v = engine.render(Values.JSON.textNode(e.getValue()), vars, budget);
      outputs.put(e.getKey(), v.isTextual() ? v.asText() : v.toString());
    }
    ObjectNode cm = Values.JSON.objectNode();
    cm.put("apiVersion", "v1");
    cm.put("kind", "ConfigMap");
    ObjectNode meta = cm.putObject("metadata");
    meta.put("name", resource + "-outputs");
    meta.put("namespace", application);
    meta.set("labels", labels.deepCopy());
    ObjectNode data = cm.putObject("data");
    outputs.forEach(data::put);
    objects.add(cm);
    return new Rendered(objects, outputs);
  }
}
