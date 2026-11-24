package io.ssp.core.modules;

import com.fasterxml.jackson.databind.JsonNode;
import io.ssp.api.modules.Module;
import io.ssp.api.modules.ModuleDefinitionSpec;
import io.ssp.sdk.SemverRange;
import io.ssp.template.Schemas;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Checks a module definition against the hub (ADR-012 step 1): core's version, the other modules,
 * conflicts, the stack, and the module's settings against its schema.
 */
public final class Resolution {
  private Resolution() {}

  /** What the hub has: core's version, its stack, and every other enabled module's version. */
  public record Hub(String coreVersion, String stack, Map<String, String> modules) {}

  public static List<String> problems(
      String name, ModuleDefinitionSpec def, Hub hub, JsonNode config, JsonNode configSchema) {
    List<String> out = new ArrayList<>();
    if (def.stacks != null && !def.stacks.isEmpty() && !def.stacks.contains(hub.stack())) {
      out.add(
          "module "
              + name
              + " does not run on stack "
              + hub.stack()
              + " (only "
              + def.stacks
              + ")");
    }
    if (def.requires != null) {
      if (def.requires.core != null
          && !SemverRange.satisfies(hub.coreVersion(), def.requires.core)) {
        out.add("needs core " + def.requires.core + ", this hub runs " + hub.coreVersion());
      }
      for (ModuleDefinitionSpec.Dependency d : def.requires.modules) {
        String v = hub.modules().get(d.name);
        if (v == null) {
          if (!d.optional) {
            out.add(
                "needs module "
                    + d.name
                    + (d.version == null ? "" : " " + d.version)
                    + ", which is not enabled");
          }
        } else if (d.version != null && !SemverRange.satisfies(v, d.version)) {
          out.add("needs module " + d.name + " " + d.version + ", this hub runs " + v);
        }
      }
    }
    for (String c : def.conflicts) {
      if (hub.modules().containsKey(c)) {
        out.add("conflicts with module " + c);
      }
    }
    if (configSchema != null) {
      // A Module without spec.config takes the defaults: validate an empty object, not null.
      var effective =
          config == null || config.isNull() || config.isMissingNode()
              ? io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().createObjectNode()
              : config;
      for (String err : Schemas.validate(configSchema, effective)) {
        out.add("config: " + err);
      }
    }
    return out;
  }

  /** Modules that need this one (and would break if it went), among the enabled ones. */
  public static List<String> dependents(String name, Map<String, ModuleDefinitionSpec> enabled) {
    List<String> out = new ArrayList<>();
    enabled.forEach((other, def) -> {
      if (!other.equals(name) && def.requires != null) {
        for (ModuleDefinitionSpec.Dependency d : def.requires.modules) {
          if (d.name.equals(name) && !d.optional) {
            out.add(other);
          }
        }
      }
    });
    return out;
  }

  /**
   * Whether moving from one version to another is a rollback the running (newer) version allows:
   * its {@code rollbackTo} says how far back it can go without data it wrote becoming unreadable.
   */
  public static String rollbackProblem(String from, String to, ModuleDefinitionSpec running) {
    if (from == null
        || SemverRange.Version.parse(to).compareTo(SemverRange.Version.parse(from)) >= 0) {
      return null;
    }
    if (running == null
        || running.rollbackTo == null
        || !SemverRange.satisfies(to, running.rollbackTo)) {
      return "rolling back from "
          + from
          + " to "
          + to
          + " is not supported by "
          + from
          + " (rollbackTo: "
          + (running == null ? "none" : running.rollbackTo)
          + ")";
    }
    return null;
  }

  static boolean enabled(Module m) {
    return m.getSpec() != null && m.getSpec().enabled;
  }
}
