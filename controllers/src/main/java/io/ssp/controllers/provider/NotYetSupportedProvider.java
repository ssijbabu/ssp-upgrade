package io.ssp.controllers.provider;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.ssp.api.v1alpha1.ClusterType;
import io.ssp.api.v1alpha1.KubernetesCluster;
import io.ssp.api.v1alpha1.Provider;
import java.util.List;

/**
 * Placeholder for providers planned for week 13 (AKS through CAPZ, VKS through the Supervisor). It
 * fails clearly instead of creating anything.
 */
public class NotYetSupportedProvider implements ClusterProvider {

  private final Provider provider;

  public NotYetSupportedProvider(Provider provider) {
    this.provider = provider;
  }

  @Override
  public Provider provider() {
    return provider;
  }

  @Override
  public List<HasMetadata> render(
      KubernetesCluster cluster, ClusterType type, String namespace, List<HasMetadata> sources) {
    throw new UnsupportedProviderException(provider);
  }

  /** Thrown when a cluster asks for a provider SSP does not implement yet. */
  public static class UnsupportedProviderException extends RuntimeException {
    public UnsupportedProviderException(Provider provider) {
      super("provider " + provider.value() + " is not implemented yet (planned for week 13)");
    }
  }
}
