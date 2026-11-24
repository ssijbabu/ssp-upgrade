package io.ssp.controllers.provider;

import io.quarkus.arc.All;
import io.ssp.api.v1alpha1.Provider;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Finds the {@link ClusterProvider} for a {@link Provider}. */
@ApplicationScoped
public class ProviderRegistry {

  private final Map<Provider, ClusterProvider> providers = new EnumMap<>(Provider.class);

  public ProviderRegistry(@All List<ClusterProvider> implemented) {
    for (Provider p : Provider.values()) {
      providers.put(p, new NotYetSupportedProvider(p));
    }
    for (ClusterProvider p : implemented) {
      providers.put(p.provider(), p);
    }
  }

  public ClusterProvider get(Provider provider) {
    return providers.get(provider);
  }

  public boolean isImplemented(Provider provider) {
    return !(providers.get(provider) instanceof NotYetSupportedProvider);
  }
}
