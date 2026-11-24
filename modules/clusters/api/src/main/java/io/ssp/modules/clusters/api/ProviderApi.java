package io.ssp.modules.clusters.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * The cluster provider API (ADR-013 contract 7), JSON over HTTP: {@code POST /clusters/v1/info} and
 * {@code POST /clusters/v1/render}. Each provider module serves it for its {@link ClusterProvider};
 * the clusters controller calls it through {@code RemoteProvider}.
 */
public final class ProviderApi {
  private ProviderApi() {}

  public static final String INFO = "/clusters/v1/info";
  public static final String RENDER = "/clusters/v1/render";

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Request {
    public KubernetesCluster cluster;
    public ClusterType type;
    public String namespace;

    /** Objects the rendering copies from (ConfigMaps the cluster type lists). */
    public List<JsonNode> sources = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Info {
    public String provider;
    public boolean remote;
    public String targetNamespace;
    public List<String> sourceConfigMaps = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Rendered {
    /** The objects to apply, in order. */
    public List<JsonNode> objects = new ArrayList<>();
  }
}
