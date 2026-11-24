package io.ssp.modules.clusters.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.util.ArrayList;
import java.util.List;

/**
 * Serves the provider API for one {@link ClusterProvider}; provider modules wrap it in a resource.
 */
public final class ProviderHandler {
  private final ClusterProvider provider;

  public ProviderHandler(ClusterProvider provider) {
    this.provider = provider;
  }

  public ProviderApi.Info info(ProviderApi.Request req) {
    ProviderApi.Info info = new ProviderApi.Info();
    info.provider = provider.provider().value();
    info.remote = provider.remote();
    if (req.cluster != null && req.type != null && req.namespace != null) {
      info.targetNamespace = provider.targetNamespace(req.cluster, req.type, req.namespace);
    }
    if (req.type != null) {
      info.sourceConfigMaps = provider.sourceConfigMaps(req.type);
    }
    return info;
  }

  public ProviderApi.Rendered render(ProviderApi.Request req) {
    List<HasMetadata> sources = new ArrayList<>();
    for (JsonNode s : req.sources) {
      sources.add(Serialization.unmarshal(s.toString(), HasMetadata.class));
    }
    ProviderApi.Rendered out = new ProviderApi.Rendered();
    for (HasMetadata o : provider.render(req.cluster, req.type, req.namespace, sources)) {
      out.objects.add(Serialization.jsonMapper().valueToTree(o));
    }
    return out;
  }
}
