package io.ssp.controllers.registration;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.rbac.PolicyRuleBuilder;
import io.fabric8.kubernetes.api.model.rbac.Role;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
import io.fabric8.kubernetes.api.model.rbac.RoleBindingBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBuilder;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.KubernetesCluster;
import io.ssp.controllers.provider.CapiObjects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builders for the OCM objects SSP creates to register a cluster. SSP uses OCM as released (KEP
 * constraint C-1): it only creates OCM API objects and the RBAC OCM's importer needs.
 */
public final class OcmObjects {

  public static final String CLUSTER_API_VERSION = "cluster.open-cluster-management.io/v1";
  public static final String MANAGED_CLUSTER = "ManagedCluster";
  public static final String SET_API_VERSION = "cluster.open-cluster-management.io/v1beta2";
  public static final String MANAGED_CLUSTER_SET = "ManagedClusterSet";
  public static final String ADDON_API_VERSION = "addon.open-cluster-management.io/v1alpha1";

  /** OCM's label for a cluster's set. Setting it needs {@code managedclustersets/join}. */
  public static final String CLUSTERSET_LABEL = "cluster.open-cluster-management.io/clusterset";

  /** OCM's registration controller, which runs the importer. */
  public static final String IMPORTER_SERVICE_ACCOUNT = "registration-controller-sa";

  public static final String IMPORTER_NAMESPACE = "open-cluster-management-hub";
  static final String IMPORT_ROLE = "ssp-ocm-import-kubeconfig";

  public static final ResourceDefinitionContext MANAGED_CLUSTER_CONTEXT =
      context(
          "cluster.open-cluster-management.io", "v1", MANAGED_CLUSTER, "managedclusters", false);
  public static final ResourceDefinitionContext MANAGED_CLUSTER_SET_CONTEXT =
      context(
          "cluster.open-cluster-management.io",
          "v1beta2",
          MANAGED_CLUSTER_SET,
          "managedclustersets",
          false);
  public static final ResourceDefinitionContext MANAGED_CLUSTER_ADDON_CONTEXT =
      context(
          "addon.open-cluster-management.io",
          "v1alpha1",
          "ManagedClusterAddOn",
          "managedclusteraddons",
          true);
  public static final ResourceDefinitionContext PLACEMENT_DECISION_CONTEXT =
      context(
          "cluster.open-cluster-management.io",
          "v1beta1",
          "PlacementDecision",
          "placementdecisions",
          true);

  public static final ResourceDefinitionContext MANIFEST_WORK_CONTEXT =
      context("work.open-cluster-management.io", "v1", "ManifestWork", "manifestworks", true);

  public static final ResourceDefinitionContext PLACEMENT_CONTEXT =
      context("cluster.open-cluster-management.io", "v1beta1", "Placement", "placements", true);

  public static final ResourceDefinitionContext SET_BINDING_CONTEXT =
      context(
          "cluster.open-cluster-management.io",
          "v1beta2",
          "ManagedClusterSetBinding",
          "managedclustersetbindings",
          true);

  public static final ResourceDefinitionContext MANIFEST_WORK_REPLICA_SET_CONTEXT =
      context(
          "work.open-cluster-management.io",
          "v1alpha1",
          "ManifestWorkReplicaSet",
          "manifestworkreplicasets",
          true);

  /**
   * Removed by a cluster's work agent once it has cleaned up; never removed if the cluster is gone.
   */
  public static final String MANIFEST_WORK_FINALIZER =
      "cluster.open-cluster-management.io/manifest-work-cleanup";

  private OcmObjects() {}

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

  /** The {@code ManagedCluster}. Its name matches the Cluster API cluster, so OCM imports it. */
  public static GenericKubernetesResource managedCluster(KubernetesCluster cluster) {
    Map<String, String> labels = new LinkedHashMap<>(CapiObjects.labels(cluster));
    labels.put(CLUSTERSET_LABEL, clusterSet(cluster));
    GenericKubernetesResource mc = new GenericKubernetesResource();
    mc.setApiVersion(CLUSTER_API_VERSION);
    mc.setKind(MANAGED_CLUSTER);
    mc.setMetadata(
        new ObjectMetaBuilder()
            .withName(cluster.getMetadata().getName())
            .withLabels(labels)
            .build());
    mc.setAdditionalProperty("spec", Map.of("hubAcceptsClient", true));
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

  /** The resource definition for an OCM object SSP writes. */
  public static ResourceDefinitionContext contextFor(GenericKubernetesResource object) {
    if (MANAGED_CLUSTER.equals(object.getKind())) {
      return MANAGED_CLUSTER_CONTEXT;
    }
    if (MANAGED_CLUSTER_SET.equals(object.getKind())) {
      return MANAGED_CLUSTER_SET_CONTEXT;
    }
    for (ResourceDefinitionContext c :
        List.of(
            MANIFEST_WORK_CONTEXT,
            PLACEMENT_CONTEXT,
            SET_BINDING_CONTEXT,
            MANIFEST_WORK_REPLICA_SET_CONTEXT)) {
      if (c.getKind().equals(object.getKind())) {
        return c;
      }
    }
    return null;
  }

  private static ResourceDefinitionContext context(
      String group, String version, String kind, String plural, boolean namespaced) {
    return new ResourceDefinitionContext.Builder()
        .withGroup(group)
        .withVersion(version)
        .withKind(kind)
        .withPlural(plural)
        .withNamespaced(namespaced)
        .build();
  }
}
