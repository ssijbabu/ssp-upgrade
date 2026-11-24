package io.ssp.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.util.Map;

/**
 * Reads and writes module sections ({@code spec.extensions.<module>}, ADR-013 contract 1) as typed
 * objects. Sections are JSON in the core types, so modules bring their own section classes.
 */
public final class Extensions {
  private Extensions() {}

  private static ObjectMapper mapper() {
    return Serialization.jsonMapper();
  }

  /** The module's section of a map of sections, or null. */
  public static <T> T get(Map<String, JsonNode> extensions, String module, Class<T> type) {
    if (extensions == null) {
      return null;
    }
    JsonNode node = extensions.get(module);
    if (node == null || node.isNull()) {
      return null;
    }
    return mapper().convertValue(node, type);
  }

  /** The module's section of an object given as JSON (spec.extensions.<module>), or null. */
  public static <T> T get(JsonNode object, String path, String module, Class<T> type) {
    if (object == null) {
      return null;
    }
    JsonNode node = object.at(path).path("extensions").path(module);
    return node.isMissingNode() || node.isNull() ? null : mapper().convertValue(node, type);
  }

  /** Writes (or, with null, removes) the module's section. */
  public static void set(Map<String, JsonNode> extensions, String module, Object section) {
    if (section == null) {
      extensions.remove(module);
    } else {
      extensions.put(module, mapper().valueToTree(section));
    }
  }

  /** A JSON tree of any value. */
  public static JsonNode tree(Object value) {
    return mapper().valueToTree(value);
  }

  /** An empty JSON object. */
  public static ObjectNode object() {
    return mapper().createObjectNode();
  }
}
