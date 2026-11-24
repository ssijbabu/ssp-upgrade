package io.ssp.modules.clusters.local;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.modules.clusters.api.ClusterProviderRegistration;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Announces this provider module to the clusters controller at start (server-side apply, so a
 * restart repairs it). The chart also ships the object; this keeps the service address current.
 */
public class Registration {
  void onStart(
      @Observes StartupEvent ev,
      KubernetesClient client,
      @ConfigProperty(name = "ssp.module.namespace", defaultValue = "ssp-module-clusters-local")
          String namespace,
      @ConfigProperty(name = "ssp.module.service", defaultValue = "ssp-clusters-local")
          String service) {
    ClusterProviderRegistration r = new ClusterProviderRegistration();
    r.setMetadata(new ObjectMetaBuilder().withName("local").build());
    ClusterProviderRegistration.Spec spec = new ClusterProviderRegistration.Spec();
    spec.module = "clusters-local";
    spec.provider = "local";
    spec.service = new ClusterProviderRegistration.Service();
    spec.service.namespace = namespace;
    spec.service.name = service;
    r.setSpec(spec);
    client.resource(r).forceConflicts().serverSideApply();
  }
}
