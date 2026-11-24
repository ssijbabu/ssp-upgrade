package io.ssp.controllers.registration;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Finds applications placed on a cluster: OCM {@code PlacementDecision}s in application namespaces
 * ({@code app-*}) that list the cluster. A cluster with applications on it is not deleted.
 */
public final class ApplicationPlacements {

  public static final String APPLICATION_NAMESPACE_PREFIX = "app-";

  private ApplicationPlacements() {}

  /** {@code <namespace>/<placement>} for each application placement that selects the cluster. */
  public static List<String> on(KubernetesClient client, String clusterName) {
    List<String> out = new ArrayList<>();
    List<GenericKubernetesResource> decisions =
        client
            .genericKubernetesResources(OcmObjects.PLACEMENT_DECISION_CONTEXT)
            .inAnyNamespace()
            .list()
            .getItems();
    for (GenericKubernetesResource d : decisions) {
      String ns = d.getMetadata().getNamespace();
      if (ns == null || !ns.startsWith(APPLICATION_NAMESPACE_PREFIX)) {
        continue;
      }
      if (selects(d, clusterName)) {
        String placement =
            d.getMetadata().getLabels() == null
                ? d.getMetadata().getName()
                : d.getMetadata()
                    .getLabels()
                    .getOrDefault(
                        "cluster.open-cluster-management.io/placement", d.getMetadata().getName());
        String ref = ns + "/" + placement;
        if (!out.contains(ref)) {
          out.add(ref);
        }
      }
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  static boolean selects(GenericKubernetesResource decision, String clusterName) {
    Object status = decision.getAdditionalProperties().get("status");
    if (!(status instanceof Map<?, ?> s) || !(s.get("decisions") instanceof List<?> list)) {
      return false;
    }
    for (Object o : list) {
      if (o instanceof Map<?, ?> m
          && clusterName.equals(((Map<String, Object>) m).get("clusterName"))) {
        return true;
      }
    }
    return false;
  }
}
