package io.ssp.controllers.environment;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.LabelSelector;
import io.fabric8.kubernetes.api.model.LabelSelectorRequirement;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.quarkiverse.operatorsdk.annotations.RBACRule;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.api.v1alpha1.EnvironmentStatus;
import io.ssp.controllers.registration.OcmObjects;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Lists the registered clusters of an {@link Environment}: {@code ManagedCluster}s labelled {@code
 * ssp.io/environment=<name>} and {@code ssp.io/stack=<stack>} that also match the environment's
 * {@code clusterSelector}. Release bindings place work on exactly these clusters (plan week 7).
 */
@ControllerConfiguration(name = "environment")
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = "managedclusters",
    verbs = {"get", "list", "watch"})
// Leader election (io.ssp.controllers.LeaderElection).
@RBACRule(
    apiGroups = "coordination.k8s.io",
    resources = "leases",
    verbs = {"get", "list", "watch", "create", "update", "patch"})
// Hardening (plan week 14): failed reconciles back off from 2 s to 5 min; one object reconciles at
// most 10 times in 10 s, so a flapping dependency cannot load the hub.
@io.javaoperatorsdk.operator.processing.retry.GradualRetry(
    maxAttempts = 50,
    initialInterval = 2000,
    intervalMultiplier = 2.0,
    maxInterval = 300000)
@io.javaoperatorsdk.operator.processing.event.rate.RateLimited(
    maxReconciliations = 10,
    within = 10,
    unit = java.util.concurrent.TimeUnit.SECONDS)
public class EnvironmentReconciler implements Reconciler<Environment> {

  /** Clusters come and go; look again regularly. */
  static final Duration RESYNC = Duration.ofMinutes(1);

  private final KubernetesClient client;

  public EnvironmentReconciler(KubernetesClient client) {
    this.client = client;
  }

  /** Any change to a cluster (for example its labels) reconciles every environment. */
  @Override
  public java.util.List<
          io.javaoperatorsdk.operator.processing.event.source.EventSource<?, Environment>>
      prepareEventSources(
          io.javaoperatorsdk.operator.api.reconciler.EventSourceContext<Environment> context) {
    var clusters =
        io.javaoperatorsdk.operator.api.config.informer.InformerEventSourceConfiguration.from(
                new io.javaoperatorsdk.operator.processing.GroupVersionKind(
                    "cluster.open-cluster-management.io", "v1", "ManagedCluster"),
                Environment.class)
            .withName("managed-clusters")
            .withSecondaryToPrimaryMapper((GenericKubernetesResource mc) ->
                java.util.Set.copyOf(
                    context
                        .getPrimaryCache()
                        .list()
                        .map(io.javaoperatorsdk.operator.processing.event.ResourceID::fromResource)
                        .toList()))
            .build();
    return java.util.List.of(
        new io.javaoperatorsdk.operator.processing.event.source.informer.InformerEventSource<>(
            clusters, context));
  }

  @Override
  public UpdateControl<Environment> reconcile(Environment env, Context<Environment> context) {
    EnvironmentStatus status = env.getStatus() == null ? new EnvironmentStatus() : env.getStatus();
    env.setStatus(status);
    List<GenericKubernetesResource> all =
        client
            .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT)
            .withLabel(Constants.LABEL_ENVIRONMENT, env.getMetadata().getName())
            .withLabel(Constants.LABEL_STACK, env.getSpec().stack)
            .list()
            .getItems();
    status.clusters =
        all.stream()
            .filter(mc -> matches(env.getSpec().clusterSelector, mc.getMetadata().getLabels()))
            .map(mc -> mc.getMetadata().getName())
            .sorted()
            .toList();
    status.observedGeneration = env.getMetadata().getGeneration();
    Conditions.set(
        status.conditions,
        Conditions.READY,
        status.clusters.isEmpty() ? Conditions.FALSE : Conditions.TRUE,
        status.clusters.isEmpty() ? "NoClusters" : "ClustersSelected",
        status.clusters.isEmpty()
            ? "no registered cluster matches"
            : String.join(", ", status.clusters),
        env.getMetadata().getGeneration());
    return UpdateControl.patchStatus(env).rescheduleAfter(RESYNC);
  }

  /** Label selector semantics (matchLabels and In, NotIn, Exists, DoesNotExist). */
  static boolean matches(LabelSelector selector, Map<String, String> labels) {
    if (selector == null) {
      return true;
    }
    Map<String, String> l = labels == null ? Map.of() : labels;
    if (selector.getMatchLabels() != null) {
      for (var e : selector.getMatchLabels().entrySet()) {
        if (!e.getValue().equals(l.get(e.getKey()))) {
          return false;
        }
      }
    }
    if (selector.getMatchExpressions() != null) {
      for (LabelSelectorRequirement r : selector.getMatchExpressions()) {
        String v = l.get(r.getKey());
        List<String> values = r.getValues() == null ? List.of() : r.getValues();
        boolean ok =
            switch (r.getOperator()) {
              case "In" -> v != null && values.contains(v);
              case "NotIn" -> v == null || !values.contains(v);
              case "Exists" -> v != null;
              case "DoesNotExist" -> v == null;
              default -> false;
            };
        if (!ok) {
          return false;
        }
      }
    }
    return true;
  }
}
