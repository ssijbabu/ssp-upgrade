package io.ssp.core.hooks;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.modules.RenderHook;
import io.ssp.api.modules.RenderHookSpec;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * The render hooks enabled modules registered (ADR-013 contract 6), by phase, in order. Listed at
 * most every few seconds: hooks change only when a module is enabled, upgraded or removed.
 */
@ApplicationScoped
public class HookRegistry {
  private static final Duration TTL = Duration.ofSeconds(5);

  private final KubernetesClient client;
  private volatile List<RenderHook> hooks = List.of();
  private volatile Instant listed = Instant.EPOCH;

  public HookRegistry(KubernetesClient client) {
    this.client = client;
  }

  public List<RenderHook> forPhase(String phase) {
    return all().stream()
        .filter(h -> phase.equals(h.getSpec().phase))
        .sorted(
            Comparator.comparingInt((RenderHook h) -> h.getSpec().order)
                .thenComparing(h -> h.getMetadata().getName()))
        .toList();
  }

  List<RenderHook> all() {
    if (Instant.now().isAfter(listed.plus(TTL))) {
      try {
        hooks = client.resources(RenderHook.class).list().getItems();
      } catch (io.fabric8.kubernetes.client.KubernetesClientException e) {
        if (e.getCode() != 404) {
          throw e;
        }
        hooks = List.of(); // the CRD is not installed yet: no module hooks
      }
      listed = Instant.now();
    }
    return hooks;
  }

  /** Test seam. */
  void set(List<RenderHook> hooks) {
    this.hooks = hooks;
    this.listed = Instant.MAX.minusSeconds(3600);
  }

  public static boolean isFreeze(RenderHook h) {
    return RenderHookSpec.FREEZE.equals(h.getSpec().phase);
  }
}
