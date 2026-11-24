package io.ssp.modules.clusters.aks;

import io.ssp.modules.clusters.api.CapiObjects;
import io.ssp.modules.clusters.api.ClusterProvider;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.ssp.modules.clusters.api.ClusterSize;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.Provider;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AKS through Cluster API Provider Azure (plan week 13): a Cluster API {@code Cluster} with the
 * type's ClusterClass (CAPZ's managed control plane and machine pool classes). AKS runs the control
 * plane, so only the workers are sized, as one machine pool. SSP always turns on workload identity
 * and the OIDC issuer (SR-5: workloads federate with Entra; nothing stored), and names the cluster;
 * everything else (subscription, location, network, private API server) comes from the type's
 * variables. CAPZ authenticates with its own workload identity on the hub; no client secret.
 */
@ApplicationScoped
public class AksProvider implements ClusterProvider {

  /** ClusterClass variables SSP sets on every AKS cluster; the ClusterClass must declare them. */
  static final String VAR_WORKLOAD_IDENTITY = "sspWorkloadIdentity";

  static final String VAR_OIDC_ISSUER = "sspOidcIssuer";
  static final String VAR_CLUSTER_NAME = "sspClusterName";

  @Override
  public Provider provider() {
    return Provider.AKS;
  }

  @Override
  public List<HasMetadata> render(
      KubernetesCluster cluster, ClusterType type, String namespace, List<HasMetadata> sources) {
    GenericKubernetesResource capi = CapiObjects.cluster(cluster, type, namespace);
    ClusterSize size = type.getSpec().getSizes().get(cluster.getSpec().getSize());
    @SuppressWarnings("unchecked")
    Map<String, Object> spec = (Map<String, Object>) capi.getAdditionalProperties().get("spec");
    @SuppressWarnings("unchecked")
    Map<String, Object> topology = (Map<String, Object>) spec.get("topology");
    topology.remove("controlPlane");
    topology.put(
        "workers",
        Map.of(
            "machinePools",
            List.of(
                Map.of(
                    "class", type.getSpec().getWorkerClass(),
                    "name", "pool0",
                    "replicas", size.getWorkers()))));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> variables =
        new ArrayList<>((List<Map<String, Object>>) topology.getOrDefault("variables", List.of()));
    variables.removeIf(v ->
        List.of(VAR_WORKLOAD_IDENTITY, VAR_OIDC_ISSUER, VAR_CLUSTER_NAME).contains(v.get("name")));
    variables.add(variable(VAR_WORKLOAD_IDENTITY, true));
    variables.add(variable(VAR_OIDC_ISSUER, true));
    variables.add(variable(VAR_CLUSTER_NAME, cluster.getMetadata().getName()));
    topology.put("variables", variables);
    // AKS clusters use Azure CNI from the ClusterClass; the pod network is not SSP's choice.
    spec.remove("clusterNetwork");
    return List.of(capi);
  }

  private static Map<String, Object> variable(String name, Object value) {
    Map<String, Object> v = new LinkedHashMap<>();
    v.put("name", name);
    v.put("value", value);
    return v;
  }
}
