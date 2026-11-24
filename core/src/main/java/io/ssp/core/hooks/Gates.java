package io.ssp.core.hooks;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.modules.Module;
import io.ssp.api.modules.ModuleDefinition;
import io.ssp.api.modules.ModuleDefinitionSpec;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Readiness gates of a binding (ADR-013 contract 3): those the binding declares, plus those enabled
 * modules register for bindings their {@code when} selects.
 */
@ApplicationScoped
public class Gates {
  public static final int DEFAULT_TIMEOUT_SECONDS = 600;

  private final KubernetesClient client;

  public Gates(KubernetesClient client) {
    this.client = client;
  }

  public List<ReleaseBindingSpec.ReadinessGate> of(ReleaseBinding b, Map<String, JsonNode> vars) {
    Map<String, ReleaseBindingSpec.ReadinessGate> out = new LinkedHashMap<>();
    if (b.getSpec().readinessGates != null) {
      b.getSpec().readinessGates.forEach(g -> out.put(g.conditionType, g));
    }
    for (ModuleDefinition d : enabledDefinitions()) {
      for (ModuleDefinitionSpec.Gate g : d.getSpec().planes.control.readinessGates) {
        if (When.holds(g.when, vars)) {
          out.putIfAbsent(
              g.condition,
              new ReleaseBindingSpec.ReadinessGate(
                  g.condition, d.getMetadata().getName(), g.timeoutSeconds));
        }
      }
    }
    return new ArrayList<>(out.values());
  }

  private List<ModuleDefinition> enabledDefinitions() {
    try {
      java.util.Set<String> enabled =
          client.resources(Module.class).list().getItems().stream()
              .filter(m -> m.getSpec() != null && m.getSpec().enabled)
              .map(m -> m.getMetadata().getName())
              .collect(java.util.stream.Collectors.toSet());
      return client.resources(ModuleDefinition.class).list().getItems().stream()
          .filter(d -> enabled.contains(d.getMetadata().getName()))
          .toList();
    } catch (io.fabric8.kubernetes.client.KubernetesClientException e) {
      if (e.getCode() == 404) {
        return List.of();
      }
      throw e;
    }
  }
}
