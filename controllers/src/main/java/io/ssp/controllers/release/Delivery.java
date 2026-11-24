package io.ssp.controllers.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.LabelSelector;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.OwnerReferenceBuilder;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.EnvironmentSpec;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.template.ApplicationRenderer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The OCM objects for one binding (KEP "From ReleaseBinding to ManifestWork"): a {@code Placement}
 * and a {@code ManifestWorkReplicaSet}, both named {@code <component>-<environment>} in {@code
 * app-<application>}, owned by the binding (deleting the binding removes them).
 */
public final class Delivery {

  /** Hash of the desired replica set spec; SSP skips the update when it is unchanged. */
  public static final String ANNOTATION_RENDER_HASH = Constants.LABEL_PREFIX + "render-hash";

  private Delivery() {}

  public static String name(String component, String environment) {
    return component + "-" + environment;
  }

  /**
   * Clusters of the application's bound sets whose {@code ssp.io/environment} is the environment,
   * and that match the environment's selector.
   */
  public static GenericKubernetesResource placement(
      ReleaseBinding b, String component, List<String> sets, EnvironmentSpec env) {
    Map<String, Object> labelSelector = new LinkedHashMap<>();
    Map<String, String> matchLabels = new LinkedHashMap<>();
    matchLabels.put(Constants.LABEL_ENVIRONMENT, b.getSpec().environment);
    matchLabels.put(Constants.LABEL_STACK, env.stack);
    List<Object> expressions = new ArrayList<>();
    LabelSelector extra = env.clusterSelector;
    if (extra != null) {
      if (extra.getMatchLabels() != null) {
        matchLabels.putAll(extra.getMatchLabels());
      }
      if (extra.getMatchExpressions() != null) {
        extra
            .getMatchExpressions()
            .forEach(e -> expressions.add(Serialization.jsonMapper().convertValue(e, Map.class)));
      }
    }
    labelSelector.put("matchLabels", matchLabels);
    if (!expressions.isEmpty()) {
      labelSelector.put("matchExpressions", expressions);
    }
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("clusterSets", sets);
    spec.put(
        "predicates",
        List.of(Map.of("requiredClusterSelector", Map.of("labelSelector", labelSelector))));
    return object(
        b,
        "cluster.open-cluster-management.io/v1beta1",
        "Placement",
        name(component, b.getSpec().environment),
        component,
        spec);
  }

  public static GenericKubernetesResource replicaSet(
      ReleaseBinding b, String component, String application, List<ObjectNode> manifests) {
    Map<String, Object> executor =
        Map.of(
            "subject",
            Map.of(
                "type",
                "ServiceAccount",
                "serviceAccount",
                Map.of(
                    "namespace", application, "name", ApplicationRenderer.executor(application))));
    List<Object> list = new ArrayList<>();
    List<Object> feedback = new ArrayList<>();
    for (ObjectNode m : manifests) {
      list.add(Serialization.jsonMapper().convertValue(m, Map.class));
      String kind = m.path("kind").asText();
      if (kind.equals("Deployment") || kind.equals("StatefulSet")) {
        feedback.add(
            Map.of(
                "resourceIdentifier",
                Map.of(
                    "group",
                    "apps",
                    "resource",
                    kind.equals("Deployment") ? "deployments" : "statefulsets",
                    "namespace",
                    m.at("/metadata/namespace").asText(),
                    "name",
                    m.at("/metadata/name").asText()),
                "conditionRules",
                ClusterHealth.deploymentConditions(),
                "feedbackRules",
                ClusterHealth.deploymentFeedback()));
      }
    }
    Map<String, Object> template = new LinkedHashMap<>();
    template.put("executor", executor);
    template.put("deleteOption", Map.of("propagationPolicy", "Foreground"));
    template.put("workload", Map.of("manifests", list));
    if (!feedback.isEmpty()) {
      template.put("manifestConfigs", feedback);
    }
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("cascadeDeletionPolicy", "Background");
    spec.put(
        "placementRefs",
        List.of(
            Map.of(
                "name",
                name(component, b.getSpec().environment),
                "rolloutStrategy",
                rollout(b.getSpec().rollout))));
    spec.put("manifestWorkTemplate", template);
    GenericKubernetesResource r =
        object(
            b,
            "work.open-cluster-management.io/v1alpha1",
            "ManifestWorkReplicaSet",
            name(component, b.getSpec().environment),
            component,
            spec);
    r.getMetadata().setAnnotations(Map.of(ANNOTATION_RENDER_HASH, hash(spec)));
    return r;
  }

  /**
   * Adoption (plan week 21, P6): only the workload objects, in the namespace that already runs
   * them. Nothing else is rendered there.
   */
  public static List<ObjectNode> adopted(List<ObjectNode> manifests, String namespace) {
    List<ObjectNode> out = new ArrayList<>();
    for (ObjectNode m : manifests) {
      String kind = m.path("kind").asText();
      if (kind.equals("Deployment") || kind.equals("StatefulSet")) {
        ObjectNode copy = m.deepCopy();
        copy.withObject("/metadata").put("namespace", namespace);
        out.add(copy);
      }
    }
    return out;
  }

  /**
   * Makes every manifest of a replica set read-only: OCM's work agent only reads the objects and
   * reports their status; it creates, changes and deletes nothing.
   */
  @SuppressWarnings("unchecked")
  public static void readOnly(GenericKubernetesResource mwrs) {
    Map<String, Object> spec = (Map<String, Object>) mwrs.getAdditionalProperties().get("spec");
    Map<String, Object> template = (Map<String, Object>) spec.get("manifestWorkTemplate");
    List<Object> configs = new ArrayList<>();
    for (Object c : (List<Object>) template.getOrDefault("manifestConfigs", List.of())) {
      Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) c);
      copy.put("updateStrategy", Map.of("type", "ReadOnly"));
      configs.add(copy);
    }
    template.put("manifestConfigs", configs);
    template.put("deleteOption", Map.of("propagationPolicy", "Orphan"));
    mwrs.getMetadata().setAnnotations(Map.of(ANNOTATION_RENDER_HASH, hash(spec)));
  }

  /** OCM's rollout strategy from the binding's. */
  static Map<String, Object> rollout(ReleaseBindingSpec.Rollout r) {
    String type = r == null || r.type == null ? "All" : r.type;
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("type", type);
    if (!"All".equals(type) && r.progressive != null) {
      Map<String, Object> p = new LinkedHashMap<>();
      if (r.progressive.maxConcurrency != null) {
        p.put("maxConcurrency", r.progressive.maxConcurrency);
      }
      if (r.progressive.minSuccessTime != null) {
        p.put("minSuccessTime", r.progressive.minSuccessTime);
      }
      out.put("ProgressivePerGroup".equals(type) ? "progressivePerGroup" : "progressive", p);
    }
    return out;
  }

  static String hash(Object spec) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(Releases.canonical(spec));
      return HexFormat.of().formatHex(d).substring(0, 16);
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static GenericKubernetesResource object(
      ReleaseBinding b,
      String apiVersion,
      String kind,
      String name,
      String component,
      Map<String, Object> spec) {
    GenericKubernetesResource r = new GenericKubernetesResource();
    r.setApiVersion(apiVersion);
    r.setKind(kind);
    Map<String, String> labels = new LinkedHashMap<>();
    labels.put(Constants.LABEL_COMPONENT, component);
    labels.put(Constants.LABEL_ENVIRONMENT, b.getSpec().environment);
    labels.put(Constants.LABEL_RELEASE_BINDING, b.getMetadata().getName());
    labels.put(Constants.LABEL_MANAGED, "true");
    r.setMetadata(
        new ObjectMetaBuilder()
            .withName(name)
            .withNamespace(b.getMetadata().getNamespace())
            .withLabels(labels)
            .withOwnerReferences(
                new OwnerReferenceBuilder()
                    .withApiVersion(b.getApiVersion())
                    .withKind(b.getKind())
                    .withName(b.getMetadata().getName())
                    .withUid(b.getMetadata().getUid())
                    .withController(true)
                    .withBlockOwnerDeletion(false)
                    .build())
            .build());
    r.setAdditionalProperty("spec", spec);
    return r;
  }
}
