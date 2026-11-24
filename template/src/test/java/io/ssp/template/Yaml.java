package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Test helpers: YAML in, canonical JSON out (sorted keys, numbers compared by value). */
final class Yaml {

  static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
  static final ObjectMapper SORTED =
      new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

  static JsonNode read(String yaml) {
    try {
      JsonNode n = YAML.readTree(yaml);
      return n == null ? Values.JSON.nullNode() : n;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static JsonNode file(String path) {
    try {
      return read(Files.readString(Path.of("..").resolve(path)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static <T> T file(String path, Class<T> type) {
    return YAML.convertValue(file(path), type);
  }

  /** Same JSON value, ignoring key order and int/long/decimal representation of whole numbers. */
  static String canonical(JsonNode n) {
    try {
      Object plain = SORTED.convertValue(normalize(n), Object.class);
      return SORTED.writeValueAsString(plain);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static JsonNode normalize(JsonNode n) {
    if (n.isObject()) {
      var o = Values.JSON.objectNode();
      n.properties().forEach(e -> o.set(e.getKey(), normalize(e.getValue())));
      return o;
    }
    if (n.isArray()) {
      var a = Values.JSON.arrayNode();
      n.forEach(x -> a.add(normalize(x)));
      return a;
    }
    if (n.isNumber() && n.asDouble() == Math.rint(n.asDouble()) && Math.abs(n.asDouble()) < 1e15) {
      return Values.JSON.numberNode(n.asLong());
    }
    return n;
  }

  private Yaml() {}
}
