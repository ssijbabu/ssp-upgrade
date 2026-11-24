package io.ssp.controllers.admission;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.ClusterComponentTypeSpec;
import io.ssp.api.v1alpha1.ClusterTraitSpec;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ComponentReleaseSpec;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.api.v1alpha1.TraitInstance;
import io.ssp.api.v1alpha1.WorkloadSpec;
import io.ssp.template.Schemas;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks a binding's overrides against the release it runs (plan week 8): parameters against the
 * frozen component type's {@code environmentConfigs} schema, each trait override against that
 * trait's schema (and the trait must be used by the release), and file names and paths.
 */
public final class OverrideRules {

  private OverrideRules() {}

  public static List<String> validate(ComponentRelease release, ReleaseBindingSpec.Overrides o) {
    List<String> problems = new ArrayList<>();
    if (o == null) {
      return problems;
    }
    ComponentReleaseSpec r = release.getSpec();
    String where = "release " + release.getMetadata().getName();
    ClusterComponentTypeSpec type =
        Serialization.jsonMapper()
            .convertValue(r.componentType.spec, ClusterComponentTypeSpec.class);
    check(
        problems,
        "overrides.parameters",
        type.environmentConfigs == null ? null : type.environmentConfigs.openAPIV3Schema,
        o.parameters,
        "component type " + r.componentType.name + " (" + where + ")");

    if (o.traits != null && !o.traits.isEmpty()) {
      Map<String, String> instances = new java.util.LinkedHashMap<>();
      if (type.traits != null) {
        type.traits.forEach(t -> instances.put(t.instance(), t.name));
      }
      if (r.traitInstances != null) {
        for (TraitInstance t : r.traitInstances) {
          instances.put(t.instance(), t.name);
        }
      }
      for (var e : o.traits.entrySet()) {
        String trait = instances.get(e.getKey());
        if (trait == null) {
          problems.add(
              "overrides.traits."
                  + e.getKey()
                  + ": the release has no trait instance "
                  + e.getKey()
                  + (instances.isEmpty()
                      ? ""
                      : " (it has: " + String.join(", ", instances.keySet()) + ")"));
          continue;
        }
        JsonNode schema =
            r.traits.stream()
                .filter(t -> t.name.equals(trait))
                .findFirst()
                .map(t -> Serialization.jsonMapper().convertValue(t.spec, ClusterTraitSpec.class))
                .map(
                    t -> t.environmentConfigs == null ? null : t.environmentConfigs.openAPIV3Schema)
                .orElse(null);
        check(problems, "overrides.traits." + e.getKey(), schema, e.getValue(), "trait " + trait);
      }
    }

    Set<String> names = new LinkedHashSet<>();
    if (o.files != null) {
      for (WorkloadSpec.File f : o.files) {
        if (f.name == null || !f.name.matches("^[-._a-zA-Z0-9]{1,253}$")) {
          problems.add(
              "overrides.files: \""
                  + f.name
                  + "\" is not a valid file name (letters, digits, '-', '_', '.')");
        } else if (!names.add(f.name)) {
          problems.add("overrides.files: " + f.name + " is listed twice");
        }
        if (f.mountPath == null || !f.mountPath.startsWith("/")) {
          problems.add("overrides.files." + f.name + ": mountPath must be an absolute path");
        }
      }
    }
    return problems;
  }

  private static void check(
      List<String> problems, String field, JsonNode schema, JsonNode value, String owner) {
    if (value == null || value.isNull()) {
      return;
    }
    if (schema == null) {
      problems.add(field + ": " + owner + " has no per-environment values to override");
      return;
    }
    for (String p : Schemas.validate(schema, Schemas.withDefaults(schema, value))) {
      problems.add(field + "." + p);
    }
  }
}
