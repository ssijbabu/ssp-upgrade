package io.ssp.modules.clusters;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.modules.clusters.api.ClusterProvider;
import io.ssp.modules.clusters.api.ClusterProvider.UnsupportedProviderException;
import io.ssp.modules.clusters.api.ClusterProviderRegistration;
import io.ssp.modules.clusters.api.Provider;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the {@link ClusterProvider} for a {@link Provider}: the provider module that registered
 * itself with a {@link ClusterProviderRegistration}. Providers are modules now (ADR-010), so the
 * clusters controller has no provider code of its own.
 */
@ApplicationScoped
public class ProviderRegistry {

  private final KubernetesClient client;
  private final Map<String, RemoteProvider> cache = new ConcurrentHashMap<>();

  /** Providers given directly (tests run a provider in process instead of over HTTP). */
  private final Map<Provider, ClusterProvider> local = new java.util.EnumMap<>(Provider.class);

  @jakarta.inject.Inject
  public ProviderRegistry(KubernetesClient client) {
    this.client = client;
  }

  /** A registry of in-process providers (tests). */
  public ProviderRegistry(java.util.List<ClusterProvider> providers) {
    this.client = null;
    providers.forEach(p -> local.put(p.provider(), p));
  }

  public ClusterProvider get(Provider provider) {
    if (client == null) {
      ClusterProvider p = local.get(provider);
      if (p == null) {
        throw new UnsupportedProviderException(provider);
      }
      return p;
    }
    ClusterProviderRegistration r = registration(provider);
    if (r == null) {
      throw new UnsupportedProviderException(provider);
    }
    String key = r.getMetadata().getName() + "@" + r.getMetadata().getResourceVersion();
    return cache.computeIfAbsent(key, k -> new RemoteProvider(r));
  }

  public boolean isImplemented(Provider provider) {
    if (client == null) {
      return local.containsKey(provider);
    }
    return registration(provider) != null;
  }

  private ClusterProviderRegistration registration(Provider provider) {
    return client.resources(ClusterProviderRegistration.class).list().getItems().stream()
        .filter(r -> provider.value().equals(r.getSpec().provider))
        .findFirst()
        .orElse(null);
  }
}
