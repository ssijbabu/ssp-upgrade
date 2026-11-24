package io.ssp.modules.identity;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.quarkus.scheduler.Scheduled;
import io.ssp.sdk.Apply;
import io.ssp.sdk.OcmObjects;
import java.util.HashSet;
import java.util.Set;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Every OCM managed cluster gets a hub SPIRE entry for its SPIRE server (plan week 11); entries of
 * clusters that left are removed. This was done by the cluster controller; as a module it covers
 * every managed cluster, whether the clusters module created it or not.
 */
public class ClusterIdentities {
  private static final Logger LOG = Logger.getLogger(ClusterIdentities.class);

  private final KubernetesClient client;
  private final String trustDomain;
  private final Apply apply = Apply.serverSide("ssp-module-identity");
  private volatile boolean missingLogged;

  static {
    Apply.resolver(g ->
        "ClusterStaticEntry".equals(g.getKind())
            ? IdentityObjects.CLUSTER_STATIC_ENTRY_CONTEXT
            : null);
  }

  public ClusterIdentities(
      KubernetesClient client,
      @ConfigProperty(name = "ssp.identity.trust-domain", defaultValue = "np.ssp.internal")
          String trustDomain) {
    this.client = client;
    this.trustDomain = trustDomain;
  }

  @Scheduled(every = "30s", delayed = "10s")
  void sync() {
    try {
      Set<String> clusters = new HashSet<>();
      for (GenericKubernetesResource mc :
          client.genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT).list().getItems()) {
        String name = mc.getMetadata().getName();
        if ("local-cluster".equals(name)) {
          continue;
        }
        clusters.add(IdentityObjects.entryName(name));
        apply.apply(client, IdentityObjects.spireServerEntry(name, trustDomain));
      }
      for (GenericKubernetesResource e :
          client
              .genericKubernetesResources(IdentityObjects.CLUSTER_STATIC_ENTRY_CONTEXT)
              .withLabel("ssp.io/module", "identity")
              .list()
              .getItems()) {
        if (!clusters.contains(e.getMetadata().getName())) {
          client
              .genericKubernetesResources(IdentityObjects.CLUSTER_STATIC_ENTRY_CONTEXT)
              .withName(e.getMetadata().getName())
              .delete();
        }
      }
    } catch (KubernetesClientException e) {
      if (e.getCode() == 404) {
        if (!missingLogged) {
          LOG.warn("SPIRE's ClusterStaticEntry API is not on this hub; clusters get no identity");
          missingLogged = true;
        }
        return;
      }
      LOG.warnf("cluster identities not synced: %s", e.getMessage());
    }
  }
}
