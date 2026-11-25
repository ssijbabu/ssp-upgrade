package io.ssp.core.conversion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.util.List;

/**
 * The mapping between ssp.io {@code v1alpha1}/{@code v1beta1} (module fields in core types) and
 * {@code v1beta2} (module sections under {@code extensions}), per kind (migration/api-changes.md).
 * Fields with no place in v1beta2 (Environment gateways, alerting, rebuild: policy objects now) are
 * kept in the annotation {@value #STASH} so that a round trip loses nothing until the module's
 * migration Job creates the policy.
 */
public final class LegacyShape {
  private LegacyShape() {}

  public static final String STASH = "ssp.io/v1beta1-fields";

  /** A field of v1beta1 and where it lives in v1beta2. */
  record Move(String from, String module, String to) {}

  static final List<Move> COMPONENT_SPEC = List.of(new Move("build", "build", null));
  static final List<Move> WORKLOAD_SPEC =
      List.of(
          new Move("dependencies", "networking", "dependencies"),
          new Move("uses", "resources", "uses"));
  static final List<Move> RELEASE_SPEC =
      List.of(
          new Move("endpointTypes", "networking", "endpointTypes"),
          new Move("build", "build", null));
  static final List<Move> BINDING_SPEC =
      List.of(
          new Move("traffic", "progressive-delivery", "traffic"),
          new Move("line", "production-stack", "line"),
          new Move("adopt", "production-stack", "adopt"));
  static final List<Move> BINDING_STATUS =
      List.of(
          new Move("rebuild", "supply-chain", "rebuild"),
          new Move("endpoints", "networking", "endpoints"),
          new Move("connections", "networking", "connections"));
  static final List<Move> COMPONENT_STATUS =
      List.of(
          new Move("lastBuiltRevision", "build", "lastBuiltRevision"),
          new Move("latestBuild", "build", "latestBuild"));
  static final List<String> ENVIRONMENT_STASHED =
      List.of("gateway", "internalGateway", "alerting", "rebuild");

  /** v1alpha1/v1beta1 object to v1beta2 (apiVersion set by the caller). */
  public static ObjectNode up(ObjectNode o) {
    ObjectNode out = o.deepCopy();
    String kind = out.path("kind").asText();
    ObjectNode spec = out.path("spec").isObject() ? (ObjectNode) out.get("spec") : null;
    ObjectNode status = out.path("status").isObject() ? (ObjectNode) out.get("status") : null;
    switch (kind) {
      case "Component" -> {
        toSections(spec, COMPONENT_SPEC);
        toSections(status, COMPONENT_STATUS);
      }
      case "Workload" -> toSections(spec, WORKLOAD_SPEC);
      case "ComponentRelease" -> {
        toSections(spec, RELEASE_SPEC);
        if (spec != null && spec.path("workload").isObject()) {
          toSections((ObjectNode) spec.get("workload"), WORKLOAD_SPEC);
        }
      }
      case "ReleaseBinding" -> {
        toSections(spec, BINDING_SPEC);
        toSections(status, BINDING_STATUS);
      }
      case "Environment" -> stash(out, spec);
      default -> {}
    }
    restoreStashedSections(out, spec);
    return out;
  }

  /**
   * Objects stored before the legacy schemas accepted extension sections kept them in the stash
   * annotation; give them back.
   */
  private static void restoreStashedSections(ObjectNode object, ObjectNode spec) {
    JsonNode ann = object.path("metadata").path("annotations");
    if (spec == null || !ann.has(STASH)) {
      return;
    }
    ObjectNode stashed = parse(ann.get(STASH).asText());
    JsonNode sections = stashed.remove("extensions");
    if (sections == null || !sections.isObject()) {
      return;
    }
    ObjectNode ext = spec.withObject("/extensions");
    sections
        .fields()
        .forEachRemaining(e -> {
          if (!ext.has(e.getKey())) {
            ext.set(e.getKey(), e.getValue());
          }
        });
    if (stashed.isEmpty()) {
      ((ObjectNode) ann).remove(STASH);
    } else {
      ((ObjectNode) ann).put(STASH, stashed.toString());
    }
  }

  /** v1beta2 object to the v1beta1 layout (apiVersion set by the caller). */
  public static ObjectNode down(ObjectNode o) {
    ObjectNode out = o.deepCopy();
    String kind = out.path("kind").asText();
    ObjectNode spec = out.path("spec").isObject() ? (ObjectNode) out.get("spec") : null;
    ObjectNode status = out.path("status").isObject() ? (ObjectNode) out.get("status") : null;
    switch (kind) {
      case "Component" -> {
        fromSections(spec, COMPONENT_SPEC);
        fromSections(status, COMPONENT_STATUS);
      }
      case "Workload" -> fromSections(spec, WORKLOAD_SPEC);
      case "ComponentRelease" -> {
        fromSections(spec, RELEASE_SPEC);
        if (spec != null && spec.path("workload").isObject()) {
          fromSections((ObjectNode) spec.get("workload"), WORKLOAD_SPEC);
        }
      }
      case "ReleaseBinding" -> {
        fromSections(spec, BINDING_SPEC);
        fromSections(status, BINDING_STATUS);
      }
      case "Environment" -> unstash(out, spec);
      default -> {}
    }
    // Sections of other modules, and readiness gates, stay where they are: the legacy versions'
    // schemas accept them (hack/v1beta2-crds.py), so the stored object keeps them.
    return out;
  }

  /** The v1beta1 layout of a release spec, for names that stay the same across versions. */
  public static ObjectNode releaseSpecForHash(ObjectNode spec) {
    ObjectNode s = spec.deepCopy();
    fromSections(s, RELEASE_SPEC);
    if (s.path("workload").isObject()) {
      fromSections((ObjectNode) s.get("workload"), WORKLOAD_SPEC);
      ObjectNode w = (ObjectNode) s.get("workload");
      if (w.path("extensions").isEmpty()) {
        w.remove("extensions");
      }
    }
    s.remove("build");
    if (s.path("extensions").isEmpty()) {
      s.remove("extensions");
    }
    return s;
  }

  static void toSections(ObjectNode node, List<Move> moves) {
    if (node == null) {
      return;
    }
    for (Move m : moves) {
      JsonNode v = node.remove(m.from());
      if (v == null || v.isNull() || (v.isContainerNode() && v.isEmpty())) {
        continue;
      }
      ObjectNode ext = node.withObject("/extensions");
      if (m.to() == null) {
        ext.set(m.module(), v);
      } else {
        ext.withObject("/" + m.module()).set(m.to(), v);
      }
    }
  }

  static void fromSections(ObjectNode node, List<Move> moves) {
    if (node == null || !node.path("extensions").isObject()) {
      return;
    }
    ObjectNode ext = (ObjectNode) node.get("extensions");
    for (Move m : moves) {
      JsonNode section = ext.get(m.module());
      if (section == null) {
        continue;
      }
      if (m.to() == null) {
        node.set(m.from(), section);
        ext.remove(m.module());
      } else if (section.has(m.to())) {
        node.set(m.from(), ((ObjectNode) section).remove(m.to()));
        if (section.isEmpty()) {
          ext.remove(m.module());
        }
      }
    }
    if (ext.isEmpty()) {
      node.remove("extensions");
    }
  }

  static void stash(ObjectNode object, ObjectNode spec) {
    if (spec == null) {
      return;
    }
    ObjectNode stashed = Serialization.jsonMapper().createObjectNode();
    for (String f : ENVIRONMENT_STASHED) {
      JsonNode v = spec.remove(f);
      if (v != null && !v.isNull()) {
        stashed.set(f, v);
      }
    }
    if (!stashed.isEmpty()) {
      ObjectNode ann = object.withObject("/metadata").withObject("/annotations");
      ObjectNode existing = parse(ann.path(STASH).asText(null));
      existing.setAll(stashed);
      ann.put(STASH, existing.toString());
    }
  }

  static void unstash(ObjectNode object, ObjectNode spec) {
    JsonNode ann = object.path("metadata").path("annotations");
    if (spec == null || !ann.has(STASH)) {
      return;
    }
    ObjectNode stashed = parse(ann.get(STASH).asText());
    for (String f : ENVIRONMENT_STASHED) {
      if (stashed.has(f)) {
        spec.set(f, stashed.get(f));
      }
    }
    ObjectNode rest = stashed.deepCopy();
    ENVIRONMENT_STASHED.forEach(rest::remove);
    if (rest.isEmpty()) {
      ((ObjectNode) ann).remove(STASH);
    } else {
      ((ObjectNode) ann).put(STASH, rest.toString());
    }
  }

  private static ObjectNode parse(String json) {
    if (json == null || json.isBlank()) {
      return Serialization.jsonMapper().createObjectNode();
    }
    try {
      return (ObjectNode) Serialization.jsonMapper().readTree(json);
    } catch (java.io.IOException | ClassCastException e) {
      return Serialization.jsonMapper().createObjectNode();
    }
  }
}
