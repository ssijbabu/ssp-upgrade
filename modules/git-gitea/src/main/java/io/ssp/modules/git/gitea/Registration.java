package io.ssp.modules.git.gitea;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.runtime.StartupEvent;
import io.ssp.api.git.GitProviderRegistration;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Announces this provider at start (ADR-015 decision 1): callers find the Gitea provider's service
 * through the GitProviderRegistration "gitea". Server-side apply, so a restart repairs it.
 */
public class Registration {
  void onStart(
      @Observes StartupEvent ev,
      KubernetesClient client,
      @ConfigProperty(name = "ssp.module.namespace", defaultValue = "ssp-module-git-gitea")
          String namespace,
      @ConfigProperty(name = "ssp.module.service", defaultValue = "ssp-git-gitea") String service) {
    GitProviderRegistration r = new GitProviderRegistration();
    r.setMetadata(new ObjectMetaBuilder().withName("gitea").build());
    GitProviderRegistration.Spec spec = new GitProviderRegistration.Spec();
    spec.module = "git-gitea";
    spec.provider = "gitea";
    spec.service = new GitProviderRegistration.Service();
    spec.service.namespace = namespace;
    spec.service.name = service;
    r.setSpec(spec);
    client.resource(r).forceConflicts().serverSideApply();
  }
}
