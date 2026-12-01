package io.ssp.modules.clusters;

import static io.ssp.sdk.OcmObjects.*;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.rbac.PolicyRuleBuilder;
import io.fabric8.kubernetes.api.model.rbac.Role;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
import io.fabric8.kubernetes.api.model.rbac.RoleBindingBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBuilder;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.modules.clusters.api.CapiObjects;
import io.ssp.modules.clusters.api.KubernetesCluster;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The OCM objects the clusters module creates to register a cluster (was in core's OcmObjects). */
public final class ClusterRegistrations {
  private ClusterRegistrations() {}

  /**
   * The cluster set a cluster belongs to: {@code team-<team>}, {@code shared-<environment>} for
   * shared clusters, and {@code platform-<stack>} for platform clusters.
   */
  public static String clusterSet(KubernetesCluster cluster) {
    String team = cluster.getSpec().getTeam();
    if (Constants.SHARED_TEAM.equals(team)) {
      return "shared-" + cluster.getSpec().getEnvironment();
    }
    if (Constants.PLATFORM_TEAM.equals(team)) {
      return "platform-" + cluster.getSpec().getStack();
    }
    return "team-" + team;
  }

  /**
   * OCM's ManagedClusterAutoApproval accepts a cluster the first time it joins unless this
   * annotation is already there; only its presence counts.
   */
  static final String AUTO_ACCEPTED_ANNOTATION =
      "open-cluster-management.io/automatically-accepted-on";

  /**
   * The {@code ManagedCluster}. Its name matches the Cluster API cluster, so OCM imports it. {@code
   * hubAcceptsClient} follows {@code spec.accepted}: a requested cluster joins only after the pull
   * request that accepts it is merged. Clusters whose spec says nothing about acceptance (made
   * before the field) stay accepted and are left to OCM, as before.
   */
  public static GenericKubernetesResource managedCluster(KubernetesCluster cluster) {
    Map<String, String> labels = new LinkedHashMap<>(CapiObjects.labels(cluster));
    labels.put(CLUSTERSET_LABEL, clusterSet(cluster));
    ObjectMetaBuilder meta =
        new ObjectMetaBuilder().withName(cluster.getMetadata().getName()).withLabels(labels);
    if (cluster.getSpec().getAccepted() != null) {
      // Acceptance is decided in Git: keep OCM's automatic acceptance away from this cluster.
      String since = cluster.getMetadata().getCreationTimestamp();
      meta.withAnnotations(Map.of(AUTO_ACCEPTED_ANNOTATION, since == null ? "" : since));
    }
    GenericKubernetesResource mc = new GenericKubernetesResource();
    mc.setApiVersion(CLUSTER_API_VERSION);
    mc.setKind(MANAGED_CLUSTER);
    mc.setMetadata(meta.build());
    mc.setAdditionalProperty("spec", Map.of("hubAcceptsClient", cluster.getSpec().accepted()));
    return mc;
  }

  /** A cluster set, created the first time a team or shared environment needs it. */
  public static GenericKubernetesResource managedClusterSet(String name) {
    GenericKubernetesResource set = new GenericKubernetesResource();
    set.setApiVersion(SET_API_VERSION);
    set.setKind(MANAGED_CLUSTER_SET);
    set.setMetadata(
        new ObjectMetaBuilder()
            .withName(name)
            .withLabels(Map.of(Constants.LABEL_MANAGED, "true"))
            .build());
    set.setAdditionalProperty(
        "spec", Map.of("clusterSelector", Map.of("selectorType", "ExclusiveClusterSetLabel")));
    return set;
  }

  /**
   * Lets OCM's importer read this cluster's kubeconfig Secret, and nothing else. OCM's own RBAC
   * does not grant it; without it the import fails with {@code KubeConfigGetFailed}.
   */
  public static List<HasMetadata> importerAccess(KubernetesCluster cluster, String namespace) {
    String name = cluster.getMetadata().getName();
    Map<String, String> labels = CapiObjects.labels(cluster);
    Role role =
        new RoleBuilder()
            .withNewMetadata()
            .withName(IMPORT_ROLE)
            .withNamespace(namespace)
            .withLabels(labels)
            .endMetadata()
            .withRules(
                new PolicyRuleBuilder()
                    .withApiGroups("")
                    .withResources("secrets")
                    .withResourceNames(name + "-kubeconfig")
                    .withVerbs("get")
                    .build())
            .build();
    RoleBinding binding =
        new RoleBindingBuilder()
            .withNewMetadata()
            .withName(IMPORT_ROLE)
            .withNamespace(namespace)
            .withLabels(labels)
            .endMetadata()
            .withNewRoleRef("rbac.authorization.k8s.io", "Role", IMPORT_ROLE)
            .addNewSubject()
            .withKind("ServiceAccount")
            .withName(IMPORTER_SERVICE_ACCOUNT)
            .withNamespace(IMPORTER_NAMESPACE)
            .endSubject()
            .build();
    return List.of(role, binding);
  }
}
