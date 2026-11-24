package io.ssp.modules.clusters.api;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.modules.clusters.api.ClusterNetwork;
import io.ssp.modules.clusters.api.ClusterSize;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.ClusterVariable;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.modules.clusters.api.KubernetesCluster;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builders for the Cluster API objects SSP creates. Kept free of I/O so they are easy to test. */
public final class CapiObjects {

  public static final String CLUSTER_API_VERSION = "cluster.x-k8s.io/v1beta2";
  public static final String CLUSTER_KIND = "Cluster";
  public static final String CRS_API_VERSION = "addons.cluster.x-k8s.io/v1beta2";
  public static final String CRS_KIND = "ClusterResourceSet";

  private static final List<String> DEFAULT_PODS = List.of("192.168.0.0/16");
  private static final List<String> DEFAULT_SERVICES = List.of("10.128.0.0/12");
  private static final String DEFAULT_SERVICE_DOMAIN = "cluster.local";

  public static final ResourceDefinitionContext CLUSTER_CONTEXT =
      context("cluster.x-k8s.io", "v1beta2", CLUSTER_KIND, "clusters");
  public static final ResourceDefinitionContext MACHINE_CONTEXT =
      context("cluster.x-k8s.io", "v1beta2", "Machine", "machines");
  public static final ResourceDefinitionContext CRS_CONTEXT =
      context("addons.cluster.x-k8s.io", "v1beta2", CRS_KIND, "clusterresourcesets");

  private CapiObjects() {}

  /** The resource definition for a Cluster API object SSP creates. */
  public static ResourceDefinitionContext contextFor(GenericKubernetesResource object) {
    if (CLUSTER_KIND.equals(object.getKind())
        && CLUSTER_API_VERSION.equals(object.getApiVersion())) {
      return CLUSTER_CONTEXT;
    }
    if (CRS_KIND.equals(object.getKind()) && CRS_API_VERSION.equals(object.getApiVersion())) {
      return CRS_CONTEXT;
    }
    throw new IllegalArgumentException(
        "no resource definition for " + object.getApiVersion() + " " + object.getKind());
  }

  private static ResourceDefinitionContext context(
      String group, String version, String kind, String plural) {
    return new ResourceDefinitionContext.Builder()
        .withGroup(group)
        .withVersion(version)
        .withKind(kind)
        .withPlural(plural)
        .withNamespaced(true)
        .build();
  }

  /** Labels every object for {@code cluster} carries. */
  public static Map<String, String> labels(KubernetesCluster cluster) {
    Map<String, String> labels = new LinkedHashMap<>();
    labels.put(Constants.LABEL_MANAGED, "true");
    labels.put(Constants.LABEL_CLUSTER, cluster.getMetadata().getName());
    labels.put(Constants.LABEL_TEAM, cluster.getSpec().getTeam());
    labels.put(Constants.LABEL_ENVIRONMENT, cluster.getSpec().getEnvironment());
    labels.put(Constants.LABEL_STACK, cluster.getSpec().getStack());
    labels.put(Constants.LABEL_TYPE, cluster.getSpec().getType());
    labels.put(Constants.LABEL_PLANE, cluster.getSpec().getPlane());
    return labels;
  }

  /** A Cluster API {@code Cluster} using the type's ClusterClass topology. */
  public static GenericKubernetesResource cluster(
      KubernetesCluster cluster, ClusterType type, String namespace) {
    ClusterSize size = type.getSpec().getSizes().get(cluster.getSpec().getSize());
    if (size == null) {
      throw new IllegalArgumentException(
          "size " + cluster.getSpec().getSize() + " is not defined by type " + typeName(type));
    }
    ClusterNetwork network = type.getSpec().getNetwork();

    Map<String, Object> clusterNetwork = new LinkedHashMap<>();
    clusterNetwork.put(
        "pods",
        Map.of("cidrBlocks", orDefault(network == null ? null : network.getPods(), DEFAULT_PODS)));
    clusterNetwork.put(
        "services",
        Map.of(
            "cidrBlocks",
            orDefault(network == null ? null : network.getServices(), DEFAULT_SERVICES)));
    clusterNetwork.put(
        "serviceDomain",
        network == null || network.getServiceDomain() == null
            ? DEFAULT_SERVICE_DOMAIN
            : network.getServiceDomain());

    Map<String, Object> topology = new LinkedHashMap<>();
    topology.put(
        "classRef",
        Map.of(
            "name", type.getSpec().getClusterClass().getName(),
            "namespace", type.getSpec().getClusterClass().getNamespace()));
    topology.put("version", cluster.getSpec().getVersion());
    topology.put("controlPlane", Map.of("replicas", size.getControlPlane()));
    topology.put(
        "workers",
        Map.of(
            "machineDeployments",
            List.of(
                Map.of(
                    "class", type.getSpec().getWorkerClass(),
                    "name", "md-0",
                    "replicas", size.getWorkers()))));
    List<Map<String, Object>> variables = new ArrayList<>();
    for (ClusterVariable v : type.getSpec().getVariables()) {
      Map<String, Object> variable = new LinkedHashMap<>();
      variable.put("name", v.getName());
      variable.put("value", v.getValue());
      variables.add(variable);
    }
    if (!variables.isEmpty()) {
      topology.put("variables", variables);
    }

    GenericKubernetesResource capi = new GenericKubernetesResource();
    capi.setApiVersion(CLUSTER_API_VERSION);
    capi.setKind(CLUSTER_KIND);
    capi.setMetadata(
        new ObjectMetaBuilder()
            .withName(cluster.getMetadata().getName())
            .withNamespace(namespace)
            .withLabels(labels(cluster))
            .build());
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("clusterNetwork", clusterNetwork);
    spec.put("topology", topology);
    capi.setAdditionalProperty("spec", spec);
    return capi;
  }

  /** A copy of {@code source} in the cluster's namespace, labelled for the cluster. */
  public static ConfigMap copyConfigMap(
      KubernetesCluster cluster, ConfigMap source, String namespace) {
    return new ConfigMapBuilder()
        .withNewMetadata()
        .withName(source.getMetadata().getName())
        .withNamespace(namespace)
        .withLabels(labels(cluster))
        .endMetadata()
        .withData(source.getData())
        .withBinaryData(source.getBinaryData())
        .build();
  }

  /**
   * A ClusterResourceSet that applies {@code configMaps} once to the cluster. Cluster API only
   * matches clusters in the same namespace, so each cluster gets its own.
   */
  public static GenericKubernetesResource clusterResourceSet(
      KubernetesCluster cluster, String namespace, List<String> configMaps) {
    GenericKubernetesResource crs = new GenericKubernetesResource();
    crs.setApiVersion(CRS_API_VERSION);
    crs.setKind(CRS_KIND);
    crs.setMetadata(
        new ObjectMetaBuilder()
            .withName("ssp-" + cluster.getMetadata().getName())
            .withNamespace(namespace)
            .withLabels(labels(cluster))
            .build());
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put(
        "clusterSelector",
        Map.of("matchLabels", Map.of(Constants.LABEL_CLUSTER, cluster.getMetadata().getName())));
    spec.put("strategy", "ApplyOnce");
    spec.put(
        "resources",
        configMaps.stream().map(name -> Map.of("kind", "ConfigMap", "name", name)).toList());
    crs.setAdditionalProperty("spec", spec);
    return crs;
  }

  private static List<String> orDefault(List<String> values, List<String> fallback) {
    return values == null || values.isEmpty() ? fallback : values;
  }

  private static String typeName(ClusterType type) {
    return type.getMetadata() == null ? "?" : type.getMetadata().getName();
  }
}
