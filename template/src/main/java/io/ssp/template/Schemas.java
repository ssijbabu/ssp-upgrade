package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Defaults and validation for parameter schemas ({@code openAPIV3Schema}), the subset types and
 * traits use: {@code type}, {@code properties}, {@code required}, {@code default}, {@code enum},
 * {@code minimum}/{@code maximum}, {@code minLength}/{@code maxLength}, {@code pattern}, {@code
 * items}, {@code minItems}/{@code maxItems}, {@code additionalProperties}, and {@code $ref} to
 * {@code #/$defs/...}. Defaults follow Kubernetes: a nested default applies only when its parent
 * exists (give the parent {@code default: {}} to always fill it).
 */
public final class Schemas {

  private Schemas() {}

  /** Returns {@code value} (or {} when null) with defaults filled in. */
  public static JsonNode withDefaults(JsonNode schema, JsonNode value) {
    JsonNode v =
        value == null || value.isNull() || value.isMissingNode()
            ? Values.JSON.objectNode()
            : value.deepCopy();
    if (schema == null || schema.isNull()) {
      return v;
    }
    return fill(schema, schema, v);
  }

  private static JsonNode fill(JsonNode root, JsonNode schema, JsonNode value) {
    schema = resolve(root, schema);
    if (value instanceof ObjectNode obj && schema.has("properties")) {
      Iterator<Map.Entry<String, JsonNode>> it = schema.get("properties").properties().iterator();
      while (it.hasNext()) {
        Map.Entry<String, JsonNode> p = it.next();
        JsonNode ps = resolve(root, p.getValue());
        JsonNode current = obj.get(p.getKey());
        if (current == null && ps.has("default")) {
          current = ps.get("default").deepCopy();
        }
        if (current != null) {
          obj.set(p.getKey(), fill(root, ps, current));
        }
      }
    }
    if (value.isArray() && schema.has("items")) {
      for (int i = 0; i < value.size(); i++) {
        ((com.fasterxml.jackson.databind.node.ArrayNode) value)
            .set(i, fill(root, schema.get("items"), value.get(i)));
      }
    }
    return value;
  }

  /** Problems with {@code value}, each as "{@code path}: message"; empty when valid. */
  public static List<String> validate(JsonNode schema, JsonNode value) {
    List<String> errors = new ArrayList<>();
    if (schema != null && !schema.isNull()) {
      check(schema, schema, value, "", errors);
    }
    return errors;
  }

  private static void check(
      JsonNode root, JsonNode schema, JsonNode v, String path, List<String> errors) {
    schema = resolve(root, schema);
    String at = path.isEmpty() ? "(root)" : path;
    if (v == null || v.isNull()) {
      if (!schema.path("nullable").asBoolean(false) && schema.has("type")) {
        errors.add(at + ": must not be null");
      }
      return;
    }
    String type = schema.path("type").asText("");
    boolean typeOk =
        switch (type) {
          case "object" -> v.isObject();
          case "array" -> v.isArray();
          case "string" -> v.isTextual();
          case "integer" ->
              v.isIntegralNumber() || (v.isNumber() && v.asDouble() == Math.rint(v.asDouble()));
          case "number" -> v.isNumber();
          case "boolean" -> v.isBoolean();
          default -> true;
        };
    if (!typeOk) {
      errors.add(at + ": must be " + article(type) + ", got " + describe(v));
      return;
    }
    if (schema.has("enum")) {
      boolean found = false;
      for (JsonNode e : schema.get("enum")) {
        found |= e.equals(v);
      }
      if (!found) {
        errors.add(at + ": must be one of " + schema.get("enum"));
      }
    }
    if (v.isNumber()) {
      if (schema.has("minimum") && v.asDouble() < schema.get("minimum").asDouble()) {
        errors.add(at + ": must be at least " + schema.get("minimum"));
      }
      if (schema.has("maximum") && v.asDouble() > schema.get("maximum").asDouble()) {
        errors.add(at + ": must be at most " + schema.get("maximum"));
      }
    }
    if (v.isTextual()) {
      String s = v.asText();
      if (schema.has("minLength") && s.length() < schema.get("minLength").asInt()) {
        errors.add(at + ": must have at least " + schema.get("minLength") + " characters");
      }
      if (schema.has("maxLength") && s.length() > schema.get("maxLength").asInt()) {
        errors.add(at + ": must have at most " + schema.get("maxLength") + " characters");
      }
      if (schema.has("pattern")
          && !Pattern.compile(schema.get("pattern").asText()).matcher(s).find()) {
        errors.add(at + ": must match " + schema.get("pattern").asText());
      }
    }
    if (v.isArray()) {
      if (schema.has("minItems") && v.size() < schema.get("minItems").asInt()) {
        errors.add(at + ": must have at least " + schema.get("minItems") + " items");
      }
      if (schema.has("maxItems") && v.size() > schema.get("maxItems").asInt()) {
        errors.add(at + ": must have at most " + schema.get("maxItems") + " items");
      }
      if (schema.has("items")) {
        for (int i = 0; i < v.size(); i++) {
          check(root, schema.get("items"), v.get(i), path + "[" + i + "]", errors);
        }
      }
    }
    if (v.isObject()) {
      JsonNode props = schema.path("properties");
      for (JsonNode r : schema.path("required")) {
        if (!v.has(r.asText())) {
          errors.add(join(path, r.asText()) + ": is required");
        }
      }
      JsonNode additional = schema.get("additionalProperties");
      v.properties()
          .forEach(e -> {
            String p = join(path, e.getKey());
            if (props.has(e.getKey())) {
              check(root, props.get(e.getKey()), e.getValue(), p, errors);
            } else if (additional != null && additional.isObject()) {
              check(root, additional, e.getValue(), p, errors);
            } else if (props.size() > 0 && (additional == null || !additional.asBoolean(true))) {
              errors.add(p + ": unknown field");
            }
          });
    }
  }

  private static JsonNode resolve(JsonNode root, JsonNode schema) {
    for (int depth = 0; schema.has("$ref") && depth < 16; depth++) {
      String ref = schema.get("$ref").asText();
      if (!ref.startsWith("#/")) {
        throw new TemplateException("only local $ref (#/...) is supported, got " + ref);
      }
      JsonNode target = root.at(ref.substring(1));
      if (target.isMissingNode()) {
        throw new TemplateException("$ref " + ref + " not found in the schema");
      }
      schema = target;
    }
    return schema;
  }

  private static String join(String path, String key) {
    return path.isEmpty() ? key : path + "." + key;
  }

  private static String article(String type) {
    return switch (type) {
      case "object", "array", "integer" -> "an " + type;
      default -> "a " + type;
    };
  }

  private static String describe(JsonNode v) {
    if (v.isObject()) {
      return "an object";
    }
    if (v.isArray()) {
      return "an array";
    }
    return v.isTextual() ? "\"" + TemplateException.fragment(v.asText()) + "\"" : v.toString();
  }
}
