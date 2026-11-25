package io.ssp.modules.observability;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import io.quarkus.scheduler.Scheduled;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.OcmObjects;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jboss.logging.Logger;

/**
 * Fleet health from the hub (plan weeks 14 and 22, SRE-5), as Prometheus gauges on {@code
 * /q/metrics}:
 *
 * <ul>
 *   <li>{@code ssp_clusters{phase}}: KubernetesClusters by phase;
 *   <li>{@code ssp_managed_clusters{available}}: OCM's view of every cluster;
 *   <li>{@code ssp_addons{addon,available}}: ManagedClusterAddOns by health;
 *   <li>{@code ssp_release_bindings{environment,state}}: bindings Ready, waiting (pending release)
 *       or not ready.
 * </ul>
 *
 * Counted every 30 s from the hub's API; the operator SDK adds reconcile counts and durations.
 */
@ApplicationScoped
public class FleetMetrics {
  /** The last problem logged, so a failing job warns once per distinct problem. */
  private volatile String lastError;

  private static final Logger LOG = Logger.getLogger(FleetMetrics.class);

  private final KubernetesClient client;
  private final MultiGauge clusters;
  private final MultiGauge managed;
  private final MultiGauge addOns;
  private final MultiGauge bindings;

  public FleetMetrics(KubernetesClient client, MeterRegistry registry) {
    this.client = client;
    this.clusters =
        MultiGauge.builder("ssp_clusters")
            .description("KubernetesClusters by phase")
            .register(registry);
    this.managed =
        MultiGauge.builder("ssp_managed_clusters")
            .description("OCM ManagedClusters by availability")
            .register(registry);
    this.addOns =
        MultiGauge.builder("ssp_addons")
            .description("ManagedClusterAddOns by availability")
            .register(registry);
    this.bindings =
        MultiGauge.builder("ssp_release_bindings")
            .description("ReleaseBindings by environment and state")
            .register(registry);
  }

  @Scheduled(every = "30s", delayed = "20s")
  void refresh() {
    try {
      Map<List<String>, Integer> byPhase = new TreeMap<>(FleetMetrics::compare);
      // Cluster requests are the clusters module's; none when it is not enabled.
      try {
        for (GenericKubernetesResource c :
            client
                .genericKubernetesResources("clusters.ssp.io/v1beta2", "KubernetesCluster")
                .list()
                .getItems()) {
          Object st = c.getAdditionalProperties().get("status");
          Object phase = st instanceof Map<?, ?> m ? m.get("phase") : null;
          byPhase.merge(
              List.of(phase == null ? "Unknown" : String.valueOf(phase)), 1, Integer::sum);
        }
      } catch (io.fabric8.kubernetes.client.KubernetesClientException e) {
        if (e.getCode() != 404) {
          throw e;
        }
      }
      clusters.register(rows(byPhase, "phase"), true);

      Map<List<String>, Integer> available = new TreeMap<>(FleetMetrics::compare);
      for (GenericKubernetesResource mc :
          client.genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT).list().getItems()) {
        available.merge(
            List.of(String.valueOf(conditionTrue(mc, "ManagedClusterConditionAvailable"))),
            1,
            Integer::sum);
      }
      managed.register(rows(available, "available"), true);

      Map<List<String>, Integer> addOnHealth = new TreeMap<>(FleetMetrics::compare);
      for (GenericKubernetesResource a :
          client
              .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_ADDON_CONTEXT)
              .inAnyNamespace()
              .list()
              .getItems()) {
        addOnHealth.merge(
            List.of(a.getMetadata().getName(), String.valueOf(conditionTrue(a, "Available"))),
            1,
            Integer::sum);
      }
      addOns.register(rows(addOnHealth, "addon", "available"), true);

      Map<List<String>, Integer> bindingStates = new TreeMap<>(FleetMetrics::compare);
      for (ReleaseBinding b :
          client.resources(ReleaseBinding.class).inAnyNamespace().list().getItems()) {
        String state =
            b.getStatus() == null
                ? "unknown"
                : b.getStatus().pendingRelease != null
                    ? "waiting"
                    : Conditions.isTrue(b.getStatus().conditions, Conditions.READY)
                        ? "ready"
                        : "not_ready";
        bindingStates.merge(List.of(b.getSpec().environment, state), 1, Integer::sum);
      }
      bindings.register(rows(bindingStates, "environment", "state"), true);
    } catch (RuntimeException e) {
      if (!String.valueOf(e.getMessage()).equals(lastError)) {
        LOG.warnf("fleet metrics not refreshed: %s", e.getMessage());
        lastError = String.valueOf(e.getMessage());
      }
    }
  }

  private static List<MultiGauge.Row<?>> rows(Map<List<String>, Integer> counts, String... tags) {
    List<MultiGauge.Row<?>> out = new ArrayList<>();
    counts.forEach((key, n) -> {
      Tags t = Tags.empty();
      for (int i = 0; i < tags.length; i++) {
        t = t.and(tags[i], key.get(i));
      }
      out.add(MultiGauge.Row.of(t, n));
    });
    return out;
  }

  @SuppressWarnings("unchecked")
  static boolean conditionTrue(GenericKubernetesResource r, String type) {
    Object status = r.getAdditionalProperties().get("status");
    if (!(status instanceof Map<?, ?> s) || !(s.get("conditions") instanceof List<?> cs)) {
      return false;
    }
    for (Object o : cs) {
      Map<String, Object> c = (Map<String, Object>) o;
      if (type.equals(c.get("type"))) {
        return "True".equals(c.get("status"));
      }
    }
    return false;
  }

  private static int compare(List<String> a, List<String> b) {
    return String.join("\u0000", a).compareTo(String.join("\u0000", b));
  }
}
