package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.primitives.UnsignedLong;
import dev.cel.common.values.CelByteString;
import dev.cel.common.values.NullValue;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Converts between Jackson trees and the Java values cel-java evaluates over. */
public final class Values {

  public static final JsonNodeFactory JSON = JsonNodeFactory.instance;

  public static final ObjectMapper MAPPER = new ObjectMapper();

  private Values() {}

  /**
   * A JSON tree as CEL input. Maps are sorted by key so that iteration (and therefore output and
   * error messages) is the same on every reconcile.
   */
  public static Object toCel(JsonNode n) {
    if (n == null || n.isNull() || n.isMissingNode()) {
      return NullValue.NULL_VALUE;
    }
    if (n.isObject()) {
      Map<String, Object> m = new TreeMap<>();
      n.properties().forEach(e -> m.put(e.getKey(), toCel(e.getValue())));
      return m;
    }
    if (n.isArray()) {
      List<Object> l = new ArrayList<>(n.size());
      n.forEach(x -> l.add(toCel(x)));
      return l;
    }
    if (n.isIntegralNumber()) {
      return n.asLong();
    }
    if (n.isNumber()) {
      return n.asDouble();
    }
    if (n.isBoolean()) {
      return n.asBoolean();
    }
    return n.asText();
  }

  /** A CEL result as JSON. {@code Optional.empty()} becomes null. */
  public static JsonNode toJson(Object v) {
    if (v == null || v instanceof NullValue || v instanceof com.google.protobuf.NullValue) {
      return JSON.nullNode();
    }
    if (v instanceof JsonNode j) {
      return j;
    }
    if (v instanceof String s) {
      return JSON.textNode(s);
    }
    if (v instanceof Boolean b) {
      return JSON.booleanNode(b);
    }
    if (v instanceof Long l) {
      return JSON.numberNode(l);
    }
    if (v instanceof Integer i) {
      return JSON.numberNode((long) i);
    }
    if (v instanceof UnsignedLong u) {
      return JSON.numberNode(u.bigIntegerValue());
    }
    if (v instanceof Double d) {
      return JSON.numberNode(d);
    }
    if (v instanceof CelByteString b) {
      return JSON.textNode(Base64.getEncoder().encodeToString(b.toByteArray()));
    }
    if (v instanceof Optional<?> o) {
      return o.map(Values::toJson).orElse(JSON.nullNode());
    }
    if (v instanceof Map<?, ?> m) {
      ObjectNode o = JSON.objectNode();
      m.forEach((k, val) -> o.set(String.valueOf(k), toJson(val)));
      return o;
    }
    if (v instanceof Iterable<?> it) {
      ArrayNode a = JSON.arrayNode();
      it.forEach(x -> a.add(toJson(x)));
      return a;
    }
    return JSON.textNode(String.valueOf(v));
  }

  /** How a value appears inside an interpolated string. */
  static String interpolate(Object v) {
    if (v instanceof String s) {
      return s;
    }
    if (v instanceof Long
        || v instanceof Integer
        || v instanceof Boolean
        || v instanceof UnsignedLong) {
      return String.valueOf(v);
    }
    if (v instanceof Double d) {
      return d == Math.rint(d) && !Double.isInfinite(d)
          ? String.valueOf(d.longValue())
          : String.valueOf(d);
    }
    if (v instanceof NullValue || v == null) {
      return "null";
    }
    return toJson(v).toString();
  }
}
