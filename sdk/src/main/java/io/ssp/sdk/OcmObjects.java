package io.ssp.sdk;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Constants;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OCM API versions, kinds and resource contexts that core and modules use. SSP uses OCM as released (KEP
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
  public static final String IMPORT_ROLE = "ssp-ocm-import-kubeconfig";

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
