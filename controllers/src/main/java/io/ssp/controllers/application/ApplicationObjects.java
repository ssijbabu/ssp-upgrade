package io.ssp.controllers.application;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.Namespace;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
import io.fabric8.kubernetes.api.model.rbac.RoleBindingBuilder;
import io.fabric8.kubernetes.api.model.rbac.Subject;
import io.fabric8.kubernetes.api.model.rbac.SubjectBuilder;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.Constants;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builders for the hub objects SSP creates for an {@link Application}. */
public final class ApplicationObjects {

  /** The platform Placement that selects the clusters of the application's sets. */
  public static final String NAMESPACE_PLACEMENT = "ssp-namespace";

  /** The RoleBinding from the owner's groups to {@link Constants#APPLICATION_TEAM_ROLE}. */
  public static final String TEAM_BINDING = "ssp-application-team";

  private ApplicationObjects() {}

  public static String namespace(String application) {
    return Constants.APPLICATION_NAMESPACE_PREFIX + application;
  }

  /** The platform-owned work that renders the application's namespace on a cluster. */
  public static String namespaceWork(String application) {
    return "ns-" + application;
  }

  public static Map<String, String> labels(Application app) {
    Map<String, String> l = new LinkedHashMap<>();
    l.put(Constants.LABEL_APPLICATION, app.getMetadata().getName());
    l.put(Constants.LABEL_TEAM, app.getSpec().owner.team);
    l.put(Constants.LABEL_MANAGED, "true");
    return l;
  }

  public static Namespace hubNamespace(Application app) {
    return new NamespaceBuilder()
        .withNewMetadata()
        .withName(namespace(app.getMetadata().getName()))
        .withLabels(labels(app))
        .endMetadata()
        .build();
  }

  /** Null when the application names no groups. */
  public static RoleBinding teamBinding(Application app) {
    List<Subject> subjects = new ArrayList<>();
    for (String g : app.getSpec().owner.groups) {
      subjects.add(
          new SubjectBuilder()
              .withKind("Group")
              .withApiGroup("rbac.authorization.k8s.io")
              .withName(g)
              .build());
    }
    if (subjects.isEmpty()) {
      return null;
    }
    return new RoleBindingBuilder()
        .withNewMetadata()
        .withName(TEAM_BINDING)
        .withNamespace(namespace(app.getMetadata().getName()))
        .withLabels(labels(app))
        .endMetadata()
        .withNewRoleRef()
        .withApiGroup("rbac.authorization.k8s.io")
        .withKind("ClusterRole")
        .withName(Constants.APPLICATION_TEAM_ROLE)
        .endRoleRef()
        .withSubjects(subjects)
        .build();
  }

  public static GenericKubernetesResource setBinding(Application app, String set) {
    return generic(
        "cluster.open-cluster-management.io/v1beta2",
        "ManagedClusterSetBinding",
        set,
        namespace(app.getMetadata().getName()),
        labels(app),
        Map.of("clusterSet", set));
  }

  public static GenericKubernetesResource namespacePlacement(Application app, List<String> sets) {
    return generic(
        "cluster.open-cluster-management.io/v1beta1",
        "Placement",
        NAMESPACE_PLACEMENT,
        namespace(app.getMetadata().getName()),
        labels(app),
        Map.of("clusterSets", sets));
  }

  /**
   * The {@code ns-<application>} work for one cluster, without executor: it runs as the work agent,
   * because it creates the namespace and the executor itself.
   */
  public static GenericKubernetesResource namespaceWork(
      Application app, String cluster, List<ObjectNode> manifests) {
    Map<String, Object> spec = new LinkedHashMap<>();
    List<Object> list = new ArrayList<>();
    manifests.forEach(m -> list.add(Serialization.jsonMapper().convertValue(m, Map.class)));
    spec.put("workload", Map.of("manifests", list));
    spec.put("deleteOption", Map.of("propagationPolicy", "Foreground"));
    return generic(
        "work.open-cluster-management.io/v1",
        "ManifestWork",
        namespaceWork(app.getMetadata().getName()),
        cluster,
        labels(app),
        spec);
  }

  private static GenericKubernetesResource generic(
      String apiVersion,
      String kind,
      String name,
      String namespace,
      Map<String, String> labels,
      Map<String, Object> spec) {
    GenericKubernetesResource r = new GenericKubernetesResource();
    r.setApiVersion(apiVersion);
    r.setKind(kind);
    r.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder()
            .withName(name)
            .withNamespace(namespace)
            .withLabels(new LinkedHashMap<>(labels))
            .build());
    r.setAdditionalProperty("spec", spec);
    return r;
  }
}
