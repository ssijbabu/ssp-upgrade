package io.ssp.modules.resources;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.OwnerReferenceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.quarkiverse.operatorsdk.annotations.RBACRule;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import io.ssp.modules.resources.api.ClusterResourceType;
import io.ssp.modules.resources.api.ClusterResourceTypeSpec;
import io.ssp.modules.resources.api.Resource;
import io.ssp.modules.resources.api.ResourceStatus;
import io.ssp.sdk.Apply;
import io.ssp.sdk.OcmObjects;
import io.ssp.template.ApplicationRenderer;
import io.ssp.template.Budget;
import io.ssp.template.TemplateException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * Managed resources (plan week 20): renders a {@link Resource} through its {@link
 * ClusterResourceType} and delivers it, like a release binding, to the application's clusters in
 * its environment (as the application's executor). Ready when the type's readiness rules hold on
 * every cluster, read through OCM status feedback. Outputs go to the status and to the ConfigMap
 * {@code <resource>-outputs}. Deleting the Resource deletes what it delivered, unless its
 * deletionPolicy is Retain (the objects stay on the clusters, unmanaged).
 */
@ControllerConfiguration(name = "resource")
// The observer API (plan week 22) checks callers' tokens and their access to the application.
@RBACRule(apiGroups = "authentication.k8s.io", resources = "tokenreviews", verbs = "create")
@RBACRule(apiGroups = "authorization.k8s.io", resources = "subjectaccessreviews", verbs = "create")
@RBACRule(
    apiGroups = "resources.ssp.io",
    resources = {"clusterresourcetypes", "resources", "resources/status"},
    verbs = {"get", "list", "watch", "patch", "update"})
@io.javaoperatorsdk.operator.processing.retry.GradualRetry(
    maxAttempts = 50,
    initialInterval = 2000,
    intervalMultiplier = 2.0,
    maxInterval = 300000)
@io.javaoperatorsdk.operator.processing.event.rate.RateLimited(
    maxReconciliations = 10,
    within = 10,
    unit = java.util.concurrent.TimeUnit.SECONDS)
public class ResourceReconciler implements Reconciler<Resource> {

  private static final Logger LOG = Logger.getLogger(ResourceReconciler.class);
  static final Duration RECHECK = Duration.ofSeconds(15);
  static final Duration RECHECK_WHEN_READY = Duration.ofMinutes(10);

  private final KubernetesClient client;
  private final Apply apply = Apply.serverSide("ssp-resources");
  private final ResourceTypeRenderer renderer = new ResourceTypeRenderer();

  public ResourceReconciler(KubernetesClient client) {
    this.client = client;
  }

  /** Placement and replica set name. */
  public static String deliveryName(String resource) {
    return "res-" + resource;
  }

  @Override
  public UpdateControl<Resource> reconcile(Resource r, Context<Resource> context) {
    ResourceStatus status = r.getStatus() == null ? new ResourceStatus() : r.getStatus();
    r.setStatus(status);
    status.observedGeneration = r.getMetadata().getGeneration();
    String ns = r.getMetadata().getNamespace();
    if (!ns.startsWith(Constants.APPLICATION_NAMESPACE_PREFIX)) {
      return failed(
          r, "NotInApplicationNamespace", "resources live in app-<application> namespaces");
    }
    String application = ns.substring(Constants.APPLICATION_NAMESPACE_PREFIX.length());
    ClusterResourceType type =
        client.resources(ClusterResourceType.class).withName(r.getSpec().type).get();
    if (type == null) {
      return failed(r, "TypeNotFound", "ClusterResourceType " + r.getSpec().type + " not found");
    }
    Environment env = client.resources(Environment.class).withName(r.getSpec().environment).get();
    if (env == null) {
      return failed(
          r, "EnvironmentNotFound", "Environment " + r.getSpec().environment + " not found");
    }
    Application app = client.resources(Application.class).withName(application).get();
    List<String> sets =
        app == null || app.getStatus() == null ? List.of() : app.getStatus().boundClusterSets;
    if (sets.isEmpty()) {
      return failed(
          r, "NoClusterSets", "application " + application + " has no bound cluster sets");
    }
    ResourceTypeRenderer.Rendered rendered;
    try {
      rendered =
          renderer.render(
              r.getSpec().type,
              type.getSpec(),
              r.getMetadata().getName(),
              application,
              r.getSpec().environment,
              r.getSpec().parameters,
              Budget.defaults());
    } catch (TemplateException e) {
      return failed(r, "RenderFailed", e.getMessage());
    }
    status.outputs = rendered.outputs();

    String name = deliveryName(r.getMetadata().getName());
    apply.apply(client, placement(r, name, sets, env));
    apply.apply(client, replicaSet(r, name, application, rendered.objects(), type.getSpec()));

    status.clusters = clusterStates(ns, name, type.getSpec().readyWhen);
    long ready = status.clusters.stream().filter(c -> Boolean.TRUE.equals(c.available)).count();
    boolean allReady = !status.clusters.isEmpty() && ready == status.clusters.size();
    Conditions.set(
        status.conditions,
        Conditions.READY,
        allReady ? Conditions.TRUE : Conditions.FALSE,
        allReady ? "Ready" : status.clusters.isEmpty() ? "NoClusters" : "Provisioning",
        allReady
            ? r.getSpec().type + " ready on " + ready + " cluster(s)"
            : status.clusters.isEmpty()
                ? "no cluster of "
                    + String.join(", ", sets)
                    + " is in environment "
                    + r.getSpec().environment
                : ready + "/" + status.clusters.size() + " clusters ready",
        r.getMetadata().getGeneration());
    LOG.debugf(
        "resource %s/%s: %d/%d ready",
        ns, r.getMetadata().getName(), ready, status.clusters.size());
    return UpdateControl.patchStatus(r).rescheduleAfter(allReady ? RECHECK_WHEN_READY : RECHECK);
  }

  private UpdateControl<Resource> failed(Resource r, String reason, String message) {
    Conditions.set(
        r.getStatus().conditions,
        Conditions.READY,
        Conditions.FALSE,
        reason,
        message,
        r.getMetadata().getGeneration());
    return UpdateControl.patchStatus(r).rescheduleAfter(Duration.ofMinutes(1));
  }

  static GenericKubernetesResource placement(
      Resource r, String name, List<String> sets, Environment env) {
    Map<String, String> match = new LinkedHashMap<>();
    match.put(Constants.LABEL_ENVIRONMENT, r.getSpec().environment);
    match.put(Constants.LABEL_STACK, env.getSpec().stack);
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("clusterSets", sets);
    spec.put(
        "predicates",
        List.of(
            Map.of(
                "requiredClusterSelector", Map.of("labelSelector", Map.of("matchLabels", match)))));
    return object(r, "cluster.open-cluster-management.io/v1beta1", "Placement", name, spec);
  }

  static GenericKubernetesResource replicaSet(
      Resource r,
      String name,
      String application,
      List<ObjectNode> objects,
      ClusterResourceTypeSpec type) {
    List<Object> manifests = new ArrayList<>();
    List<Object> configs = new ArrayList<>();
    for (ObjectNode o : objects) {
      manifests.add(Serialization.jsonMapper().convertValue(o, Map.class));
      List<Map<String, Object>> paths = new ArrayList<>();
      for (int i = 0; i < type.readyWhen.size(); i++) {
        ClusterResourceTypeSpec.ReadyWhen w = type.readyWhen.get(i);
        if (w.kind.equals(o.path("kind").asText())) {
          paths.add(Map.of("name", "ready-" + i, "path", w.jsonPath));
        }
      }
      if (!paths.isEmpty()) {
        ClusterResourceTypeSpec.ReadyWhen w =
            type.readyWhen.stream()
                .filter(x -> x.kind.equals(o.path("kind").asText()))
                .findFirst()
                .orElseThrow();
        configs.add(
            Map.of(
                "resourceIdentifier",
                Map.of(
                    "group",
                    w.group == null ? "" : w.group,
                    "resource",
                    w.resource,
                    "namespace",
                    o.at("/metadata/namespace").asText(),
                    "name",
                    o.at("/metadata/name").asText()),
                "feedbackRules",
                List.of(Map.of("type", "JSONPaths", "jsonPaths", paths))));
      }
    }
    Map<String, Object> template = new LinkedHashMap<>();
    template.put(
        "executor",
        Map.of(
            "subject",
            Map.of(
                "type",
                "ServiceAccount",
                "serviceAccount",
                Map.of(
                    "namespace", application, "name", ApplicationRenderer.executor(application)))));
    template.put(
        "deleteOption",
        Map.of(
            "propagationPolicy",
            "Retain".equals(r.getSpec().deletionPolicy) ? "Orphan" : "Foreground"));
    template.put("workload", Map.of("manifests", manifests));
    if (!configs.isEmpty()) {
      template.put("manifestConfigs", configs);
    }
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put(
        "placementRefs", List.of(Map.of("name", name, "rolloutStrategy", Map.of("type", "All"))));
    spec.put("manifestWorkTemplate", template);
    return object(
        r, "work.open-cluster-management.io/v1alpha1", "ManifestWorkReplicaSet", name, spec);
  }

  private static GenericKubernetesResource object(
      Resource r, String apiVersion, String kind, String name, Map<String, Object> spec) {
    GenericKubernetesResource o = new GenericKubernetesResource();
    o.setApiVersion(apiVersion);
    o.setKind(kind);
    o.setMetadata(
        new ObjectMetaBuilder()
            .withName(name)
            .withNamespace(r.getMetadata().getNamespace())
            .withLabels(
                Map.of(
                    "ssp.io/resource",
                    r.getMetadata().getName(),
                    Constants.LABEL_ENVIRONMENT,
                    r.getSpec().environment,
                    Constants.LABEL_MANAGED,
                    "true"))
            .withOwnerReferences(
                new OwnerReferenceBuilder()
                    .withApiVersion(r.getApiVersion())
                    .withKind(r.getKind())
                    .withName(r.getMetadata().getName())
                    .withUid(r.getMetadata().getUid())
                    .withController(true)
                    .withBlockOwnerDeletion(false)
                    .build())
            .build());
    o.setAdditionalProperty("spec", spec);
    return o;
  }

  /** Per cluster: applied, and every readiness rule holds. */
  @SuppressWarnings("unchecked")
  List<ReleaseBindingStatus.ClusterState> clusterStates(
      String ns, String name, List<ClusterResourceTypeSpec.ReadyWhen> rules) {
    List<ReleaseBindingStatus.ClusterState> out = new ArrayList<>();
    for (GenericKubernetesResource w :
        client
            .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
            .inAnyNamespace()
            .withLabel("work.open-cluster-management.io/manifestworkreplicaset", ns + "." + name)
            .list()
            .getItems()) {
      ReleaseBindingStatus.ClusterState s = new ReleaseBindingStatus.ClusterState();
      s.name = w.getMetadata().getNamespace();
      Map<String, Object> st =
          (Map<String, Object>) w.getAdditionalProperties().getOrDefault("status", Map.of());
      s.applied = conditionTrue(st, "Applied");
      s.available = s.applied && rulesHold(st, rules);
      s.state = s.available ? "Ready" : s.applied ? "Provisioning" : "NotApplied";
      out.add(s);
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  static boolean rulesHold(
      Map<String, Object> workStatus, List<ClusterResourceTypeSpec.ReadyWhen> rules) {
    if (rules == null || rules.isEmpty()) {
      return true;
    }
    Map<String, Object> rs =
        (Map<String, Object>) workStatus.getOrDefault("resourceStatus", Map.of());
    List<Map<String, Object>> manifests =
        (List<Map<String, Object>>) rs.getOrDefault("manifests", List.of());
    for (int i = 0; i < rules.size(); i++) {
      ClusterResourceTypeSpec.ReadyWhen rule = rules.get(i);
      boolean seen = false;
      for (Map<String, Object> m : manifests) {
        Map<String, Object> meta = (Map<String, Object>) m.getOrDefault("resourceMeta", Map.of());
        if (!rule.kind.equals(meta.get("kind"))) {
          continue;
        }
        seen = true;
        String value = feedback(m, "ready-" + i);
        if (!rule.equals.equals(value)) {
          return false;
        }
      }
      if (!seen) {
        return false;
      }
    }
    return true;
  }

  @SuppressWarnings("unchecked")
  static String feedback(Map<String, Object> manifest, String name) {
    Map<String, Object> fb =
        (Map<String, Object>) manifest.getOrDefault("statusFeedback", Map.of());
    for (Map<String, Object> v : (List<Map<String, Object>>) fb.getOrDefault("values", List.of())) {
      if (name.equals(v.get("name"))) {
        Map<String, Object> f = (Map<String, Object>) v.getOrDefault("fieldValue", Map.of());
        for (String k : List.of("string", "integer", "boolean", "jsonRaw")) {
          if (f.get(k) != null) {
            return String.valueOf(f.get(k));
          }
        }
      }
    }
    return null;
  }

  @SuppressWarnings("unchecked")
  private static boolean conditionTrue(Map<String, Object> status, String type) {
    for (Map<String, Object> c :
        (List<Map<String, Object>>) status.getOrDefault("conditions", List.of())) {
      if (type.equals(c.get("type"))) {
        return "True".equals(c.get("status"));
      }
    }
    return false;
  }
}
