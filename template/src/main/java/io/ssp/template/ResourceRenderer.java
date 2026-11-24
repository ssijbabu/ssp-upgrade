package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.api.v1alpha1.ResourceTemplate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders a list of {@link ResourceTemplate}s: {@code includeWhen}, {@code forEach} and {@code
 * var}.
 */
public final class ResourceRenderer {

  private final TemplateEngine engine;

  public ResourceRenderer(TemplateEngine engine) {
    this.engine = engine;
  }

  /**
   * Renders each template. {@code where} names the owner in messages, for example {@code "component
   * type web-service"}.
   */
  public List<ObjectNode> render(
      List<ResourceTemplate> templates, Map<String, JsonNode> vars, Budget budget, String where) {
    List<ObjectNode> out = new ArrayList<>();
    if (templates == null) {
      return out;
    }
    int n = 0;
    for (ResourceTemplate t : templates) {
      String label = where + ", resource " + (t.id != null ? t.id : "#" + n);
      n++;
      try {
        for (Map<String, JsonNode> itemVars : iterations(t, vars, budget)) {
          if (t.includeWhen != null
              && !t.includeWhen.isBlank()
              && !engine.condition(t.includeWhen, itemVars, budget)) {
            continue;
          }
          if (t.template == null) {
            throw new TemplateException("template is missing");
          }
          JsonNode rendered = engine.render(t.template, itemVars, budget);
          if (rendered.isNull()) {
            continue;
          }
          if (!(rendered instanceof ObjectNode obj)
              || !obj.path("apiVersion").isTextual()
              || !obj.path("kind").isTextual()
              || !obj.path("metadata").path("name").isTextual()
              || obj.path("metadata").path("name").asText().isBlank()) {
            throw new TemplateException(
                "the rendered object needs apiVersion, kind and metadata.name");
          }
          out.add(obj);
        }
      } catch (TemplateException e) {
        throw new TemplateException(label + ": " + e.getMessage(), e);
      }
    }
    return out;
  }

  /** One set of variables per {@code forEach} item, or just {@code vars}. */
  private List<Map<String, JsonNode>> iterations(
      ResourceTemplate t, Map<String, JsonNode> vars, Budget budget) {
    if (t.forEach == null || t.forEach.isBlank()) {
      return List.of(vars);
    }
    String var = t.var == null || t.var.isBlank() ? "item" : t.var;
    if (vars.containsKey(var)) {
      throw new TemplateException("var " + var + " hides a template variable; choose another name");
    }
    JsonNode items = engine.evaluate(TemplateEngine.strip(t.forEach), vars, budget);
    List<Map<String, JsonNode>> out = new ArrayList<>();
    if (items.isArray()) {
      items.forEach(i -> out.add(with(vars, var, i)));
    } else if (items.isObject()) {
      // Map entries in key order, as {key, value}.
      new java.util.TreeMap<String, JsonNode>(toMap(items))
          .forEach((k, v) -> {
            ObjectNode entry = Values.JSON.objectNode();
            entry.put("key", k);
            entry.set("value", v);
            out.add(with(vars, var, entry));
          });
    } else if (!items.isNull()) {
      throw new TemplateException("forEach must give a list or a map, got " + items);
    }
    return out;
  }

  private static Map<String, JsonNode> toMap(JsonNode obj) {
    Map<String, JsonNode> m = new LinkedHashMap<>();
    obj.properties().forEach(e -> m.put(e.getKey(), e.getValue()));
    return m;
  }

  private static Map<String, JsonNode> with(
      Map<String, JsonNode> vars, String name, JsonNode value) {
    Map<String, JsonNode> m = new LinkedHashMap<>(vars);
    m.put(name, value);
    return m;
  }
}
