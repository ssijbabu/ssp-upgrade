package io.ssp.modules.clusters.vks;

import io.ssp.modules.clusters.api.CapiObjects;
import io.ssp.modules.clusters.api.ClusterProvider;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.ClusterTypeSpec;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.Provider;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * VKS (plan week 13): the cluster is a Cluster API {@code Cluster} on the vSphere Supervisor, in
 * the team's vSphere Namespace, using a VKS ClusterClass (for example {@code
 * builtin-generic-v3.4.0}). The reconciler applies it there as SSP's ServiceAccount in that
 * namespace, reads its status there, and copies the guest cluster's kubeconfig to the hub for the
 * OCM import.
 */
@ApplicationScoped
public class VksProvider implements ClusterProvider {

  @Override
  public Provider provider() {
    return Provider.VKS;
  }

  @Override
  public boolean remote() {
    return true;
  }

  @Override
  public String targetNamespace(KubernetesCluster cluster, ClusterType type, String hubNamespace) {
    ClusterTypeSpec.Supervisor s = supervisor(type);
    String template =
        s.namespaceTemplate == null || s.namespaceTemplate.isBlank()
            ? "{team}-{stack}"
            : s.namespaceTemplate;
    return template
        .replace("{team}", cluster.getSpec().getTeam())
        .replace("{stack}", cluster.getSpec().getStack());
  }

  @Override
  public List<HasMetadata> render(
      KubernetesCluster cluster, ClusterType type, String namespace, List<HasMetadata> sources) {
    ClusterTypeSpec.Supervisor s = supervisor(type);
    GenericKubernetesResource capi =
        CapiObjects.cluster(cluster, type, targetNamespace(cluster, type, namespace));
    @SuppressWarnings("unchecked")
    Map<String, Object> spec = (Map<String, Object>) capi.getAdditionalProperties().get("spec");
    @SuppressWarnings("unchecked")
    Map<String, Object> topology = (Map<String, Object>) spec.get("topology");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> variables =
        new ArrayList<>((List<Map<String, Object>>) topology.getOrDefault("variables", List.of()));
    if (s.vmClass != null) {
      variables.add(variable("vmClass", s.vmClass));
    }
    if (s.storageClass != null) {
      variables.add(variable("storageClass", s.storageClass));
    }
    if (!variables.isEmpty()) {
      topology.put("variables", variables);
    }
    return List.of(capi);
  }

  static ClusterTypeSpec.Supervisor supervisor(ClusterType type) {
    ClusterTypeSpec.Supervisor s = type.getSpec().getSupervisor();
    if (s == null || s.kubeconfigSecret == null) {
      throw new IllegalArgumentException(
          "type "
              + type.getMetadata().getName()
              + " is vks but has no spec.supervisor.kubeconfigSecret");
    }
    return s;
  }

  private static Map<String, Object> variable(String name, Object value) {
    Map<String, Object> v = new LinkedHashMap<>();
    v.put("name", name);
    v.put("value", value);
    return v;
  }
}
