package io.ssp.sdk;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.modules.Module;
import io.ssp.api.modules.ModuleStatus;
import java.util.Set;
import java.util.stream.Collectors;

/** Which modules are enabled on this hub, for optional dependencies (02 Module package). */
public final class Modules {
  private Modules() {}

  /** Names of the modules that are enabled and Ready. */
  public static Set<String> ready(KubernetesClient client) {
    return client.resources(Module.class).list().getItems().stream()
        .filter(m -> m.getSpec() != null && m.getSpec().enabled)
        .filter(m -> m.getStatus() != null && ModuleStatus.READY.equals(m.getStatus().phase))
        .map(m -> m.getMetadata().getName())
        .collect(Collectors.toSet());
  }

  /** From the environment the module manager sets (SSP_MODULES=a,b,c), without a hub call. */
  public static Set<String> fromEnvironment() {
    String v = System.getenv("SSP_MODULES");
    return v == null || v.isBlank() ? Set.of() : Set.of(v.split(","));
  }
}
