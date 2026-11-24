package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** RFC 6902 {@code add}, {@code remove} and {@code replace} on a Jackson tree (in place). */
final class JsonPatch {

  private JsonPatch() {}

  static void apply(JsonNode doc, String op, String path, JsonNode value) {
    if (!path.startsWith("/")) {
      throw new TemplateException("patch path must start with /: " + path);
    }
    String[] parts = path.substring(1).split("/", -1);
    JsonNode parent = doc;
    for (int i = 0; i < parts.length - 1; i++) {
      parent = child(parent, unescape(parts[i]), path);
    }
    String last = unescape(parts[parts.length - 1]);
    switch (op) {
      case "add" -> add(parent, last, value, path);
      case "remove" -> remove(parent, last, path);
      case "replace" -> {
        remove(parent, last, path);
        add(parent, last, value, path);
      }
      default ->
          throw new TemplateException(
              "unsupported patch op " + op + " (use add, remove or replace)");
    }
  }

  private static JsonNode child(JsonNode parent, String key, String path) {
    JsonNode c = parent.isArray() ? parent.get(index(parent, key, path, false)) : parent.get(key);
    if (c == null || !c.isContainerNode()) {
      throw new TemplateException("patch path " + path + " does not exist in the rendered object");
    }
    return c;
  }

  private static void add(JsonNode parent, String key, JsonNode value, String path) {
    if (parent instanceof ObjectNode o) {
      o.set(key, value);
    } else if (parent instanceof ArrayNode a) {
      if ("-".equals(key)) {
        a.add(value);
      } else {
        a.insert(index(a, key, path, true), value);
      }
    }
  }

  private static void remove(JsonNode parent, String key, String path) {
    if (parent instanceof ObjectNode o) {
      if (!o.has(key)) {
        throw new TemplateException(
            "patch path " + path + " does not exist in the rendered object");
      }
      o.remove(key);
    } else if (parent instanceof ArrayNode a) {
      a.remove(index(a, key, path, false));
    }
  }

  private static int index(JsonNode array, String key, String path, boolean forAdd) {
    try {
      int i = Integer.parseInt(key);
      if (i < 0 || i > array.size() || (!forAdd && i == array.size())) {
        throw new TemplateException("patch path " + path + ": index " + i + " out of range");
      }
      return i;
    } catch (NumberFormatException e) {
      throw new TemplateException("patch path " + path + ": " + key + " is not an array index");
    }
  }

  private static String unescape(String s) {
    return s.replace("~1", "/").replace("~0", "~");
  }
}
