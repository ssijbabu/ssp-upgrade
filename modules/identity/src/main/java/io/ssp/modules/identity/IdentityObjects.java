package io.ssp.modules.identity;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.CapiObjects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Workload identity objects SSP keeps on the hub (plan week 11).
 *
 * <p>Every cluster runs its own SPIRE server (the {@code ssp-spire} add-on), nested under the
 * hub's. Its sidecar agent attests to the hub with the cluster's add-on certificate, which gives it
 * the agent ID {@code spiffe://<trust domain>/spire/agent/x509pop/cluster/<cluster>}. The hub
 * issues the cluster's server a downstream identity (an intermediate CA) only for the entry below,
 * which SPIRE's controller manager on the hub turns into a registration entry.
 */
public final class IdentityObjects {

  public static final ResourceDefinitionContext CLUSTER_STATIC_ENTRY_CONTEXT =
      new ResourceDefinitionContext.Builder()
          .withGroup("spire.spiffe.io")
          .withVersion("v1alpha1")
          .withKind("ClusterStaticEntry")
          .withPlural("clusterstaticentries")
          .withNamespaced(false)
          .build();

  /** The uid the cluster's SPIRE server runs as (the add-on sets it); its agent selects on it. */
  static final String SERVER_SELECTOR = "unix:uid:1000";

  private IdentityObjects() {}

  public static String entryName(String cluster) {
    return "cluster-" + cluster + "-spire-server";
  }

  /** The SPIFFE ID of a cluster's SPIRE server. */
  public static String serverId(String trustDomain, String cluster) {
    return "spiffe://" + trustDomain + "/cluster/" + cluster + "/spire-server";
  }

  /** The ID the hub gives a cluster's upstream agent (x509pop with SSP's agent path template). */
  public static String agentId(String trustDomain, String cluster) {
    return "spiffe://" + trustDomain + "/spire/agent/x509pop/cluster/" + cluster;
  }

  /** The hub's registration entry for a cluster's SPIRE server. */
  public static GenericKubernetesResource spireServerEntry(
      KubernetesCluster cluster, String trustDomain) {
    String name = cluster.getMetadata().getName();
    GenericKubernetesResource entry = new GenericKubernetesResource();
    entry.setApiVersion("spire.spiffe.io/v1alpha1");
    entry.setKind("ClusterStaticEntry");
    entry.setMetadata(
        new ObjectMetaBuilder()
            .withName(entryName(name))
            .withLabels(new LinkedHashMap<>(CapiObjects.labels(cluster)))
            .build());
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("spiffeID", serverId(trustDomain, name));
    spec.put("parentID", agentId(trustDomain, name));
    spec.put("selectors", List.of(SERVER_SELECTOR));
    spec.put("downstream", true);
    entry.setAdditionalProperty("spec", spec);
    return entry;
  }
}
