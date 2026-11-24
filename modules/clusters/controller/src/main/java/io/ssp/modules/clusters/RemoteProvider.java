package io.ssp.modules.clusters;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.modules.clusters.api.ClusterProvider;
import io.ssp.modules.clusters.api.ClusterProviderRegistration;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.Provider;
import io.ssp.modules.clusters.api.ProviderApi;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * A {@link ClusterProvider} served by a provider module over the provider API. One per {@link
 * ClusterProviderRegistration}; info answers are cached per cluster type generation.
 */
public class RemoteProvider implements ClusterProvider {

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  private final Provider provider;
  private final String base;
  private final java.util.Map<String, ProviderApi.Info> info =
      new java.util.concurrent.ConcurrentHashMap<>();

  public RemoteProvider(ClusterProviderRegistration registration) {
    this.provider =
        Provider.valueOf(registration.getSpec().provider.toUpperCase(java.util.Locale.ROOT));
    var s = registration.getSpec().service;
    this.base = "http://" + s.name + "." + s.namespace + ".svc:" + s.port;
  }

  RemoteProvider(Provider provider, String base) {
    this.provider = provider;
    this.base = base;
  }

  @Override
  public Provider provider() {
    return provider;
  }

  @Override
  public List<HasMetadata> render(
      KubernetesCluster cluster, ClusterType type, String namespace, List<HasMetadata> sources) {
    ProviderApi.Request req = request(cluster, type, namespace);
    for (HasMetadata s : sources) {
      req.sources.add(Serialization.jsonMapper().valueToTree(s));
    }
    ProviderApi.Rendered out = post(ProviderApi.RENDER, req, ProviderApi.Rendered.class);
    List<HasMetadata> objects = new ArrayList<>();
    for (JsonNode o : out.objects) {
      objects.add(Serialization.unmarshal(o.toString(), HasMetadata.class));
    }
    return objects;
  }

  @Override
  public boolean remote() {
    return info(null, null, null).remote;
  }

  @Override
  public String targetNamespace(KubernetesCluster cluster, ClusterType type, String hubNamespace) {
    ProviderApi.Info i = info(cluster, type, hubNamespace);
    return i.targetNamespace == null ? hubNamespace : i.targetNamespace;
  }

  @Override
  public List<String> sourceConfigMaps(ClusterType type) {
    return info(null, type, null).sourceConfigMaps;
  }

  private ProviderApi.Info info(KubernetesCluster cluster, ClusterType type, String namespace) {
    String key =
        (type == null
                ? ""
                : type.getMetadata().getName() + "@" + type.getMetadata().getGeneration())
            + "/"
            + (cluster == null ? "" : cluster.getMetadata().getName())
            + "/"
            + (namespace == null ? "" : namespace);
    return info.computeIfAbsent(
        key,
        k -> post(ProviderApi.INFO, request(cluster, type, namespace), ProviderApi.Info.class));
  }

  private static ProviderApi.Request request(
      KubernetesCluster cluster, ClusterType type, String namespace) {
    ProviderApi.Request req = new ProviderApi.Request();
    req.cluster = cluster;
    req.type = type;
    req.namespace = namespace;
    return req;
  }

  private <T> T post(String path, Object body, Class<T> type) {
    try {
      HttpRequest req =
          HttpRequest.newBuilder(URI.create(base + path))
              .timeout(Duration.ofSeconds(20))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(Serialization.asJson(body)))
              .build();
      HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() >= 300) {
        throw new IllegalStateException(
            "provider "
                + provider.value()
                + " "
                + path
                + ": "
                + res.statusCode()
                + " "
                + res.body());
      }
      return Serialization.jsonMapper().readValue(res.body(), type);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("provider " + provider.value() + " interrupted", e);
    } catch (java.io.IOException e) {
      throw new IllegalStateException(
          "provider " + provider.value() + " unreachable: " + e.getMessage(), e);
    }
  }
}
