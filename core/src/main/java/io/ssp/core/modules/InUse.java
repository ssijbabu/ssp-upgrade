package io.ssp.core.modules;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.ModuleDefinitionSpec;
import io.ssp.api.modules.ModuleStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What keeps a module from being removed (ADR-012): objects its definition blocks on, core objects
 * with its section, components that use its traits or component types, and modules that need it.
 */
public class InUse {
  private static final List<String[]> SECTION_KINDS =
      List.of(
          new String[] {"ssp.io", "v1beta2", "components"},
          new String[] {"ssp.io", "v1beta2", "workloads"},
          new String[] {"ssp.io", "v1beta2", "releasebindings"},
          new String[] {"ssp.io", "v1beta2", "environments"},
          new String[] {"ssp.io", "v1beta2", "applications"});

  private final KubernetesClient client;

  public InUse(KubernetesClient client) {
    this.client = client;
  }

  public List<ModuleStatus.InUse> check(
      String module,
      ModuleDefinitionSpec def,
      Set<String> traits,
      Set<String> componentTypes,
      List<String> dependents) {
    List<ModuleStatus.InUse> out = new ArrayList<>();
    for (ModuleDefinitionSpec.Blocker b : def.uninstall.blockWhile) {
      List<String> names = new ArrayList<>();
      for (JsonNode item : list(b.group, b.version == null ? "v1beta2" : b.version, b.resource)) {
        if (b.phase == null || b.phase.equals(item.path("status").path("phase").asText())) {
          names.add(name(item));
        }
      }
      add(out, b.resource + (b.phase == null ? "" : " (" + b.phase + ")"), names);
    }
    for (String[] k : SECTION_KINDS) {
      List<String> names = new ArrayList<>();
      for (JsonNode item : list(k[0], k[1], k[2])) {
        if (item.path("spec").path("extensions").has(module)) {
          names.add(name(item));
        }
      }
      add(out, k[2] + " with spec.extensions." + module, names);
    }
    if (!traits.isEmpty() || !componentTypes.isEmpty()) {
      List<String> names = new ArrayList<>();
      for (JsonNode c : list("ssp.io", "v1beta2", "components")) {
        boolean uses = componentTypes.contains(c.path("spec").path("type").asText());
        for (JsonNode t : c.path("spec").path("traits")) {
          uses |= traits.contains(t.path("name").asText());
        }
        if (uses) {
          names.add(name(c));
        }
      }
      add(out, "components using the module's traits or types", names);
    }
    add(out, "modules that need it", dependents);
    return out;
  }

  private static void add(List<ModuleStatus.InUse> out, String what, List<String> names) {
    if (!names.isEmpty()) {
      out.add(
          new ModuleStatus.InUse(
              what, names.size(), names.size() > 10 ? names.subList(0, 10) : names));
    }
  }

  private static String name(JsonNode item) {
    String ns = item.path("metadata").path("namespace").asText("");
    return (ns.isEmpty() ? "" : ns + "/") + item.path("metadata").path("name").asText();
  }

  /** Items of a resource across all namespaces, empty when the API does not exist. */
  List<JsonNode> list(String group, String version, String resource) {
    String path =
        (group == null || group.isEmpty() ? "/api/" + version : "/apis/" + group + "/" + version)
            + "/"
            + resource;
    try {
      JsonNode list = Serialization.jsonMapper().readTree(client.raw(path));
      List<JsonNode> out = new ArrayList<>();
      if (list != null) {
        list.path("items").forEach(out::add);
      }
      return out;
    } catch (KubernetesClientException | java.io.IOException | IllegalArgumentException e) {
      return List.of();
    }
  }
}
