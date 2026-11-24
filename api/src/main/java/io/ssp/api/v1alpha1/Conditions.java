package io.ssp.api.v1alpha1;

import io.fabric8.kubernetes.api.model.Condition;
import io.fabric8.kubernetes.api.model.ConditionBuilder;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

/** Condition types and helpers for SSP status. */
public final class Conditions {

  public static final String INFRASTRUCTURE_READY = "InfrastructureReady";
  public static final String CONTROL_PLANE_READY = "ControlPlaneReady";
  public static final String WORKERS_READY = "WorkersReady";
  public static final String REGISTERED = "Registered";
  public static final String ADD_ONS_HEALTHY = "AddOnsHealthy";
  public static final String READY = "Ready";

  // Application
  public static final String NAMESPACE_READY = "NamespaceReady";
  public static final String CLUSTER_SETS_BOUND = "ClusterSetsBound";
  public static final String NAMESPACES_RENDERED = "NamespacesRendered";
  public static final String REPOSITORY_CONNECTED = "RepositoryConnected";

  // Component and ReleaseBinding
  public static final String RELEASED = "Released";
  public static final String RENDERED = "Rendered";
  public static final String DELIVERED = "Delivered";
  public static final String AVAILABLE = "Available";

  public static final String TRUE = "True";
  public static final String FALSE = "False";
  public static final String UNKNOWN = "Unknown";

  private Conditions() {}

  public static Optional<Condition> find(List<Condition> conditions, String type) {
    if (conditions == null) {
      return Optional.empty();
    }
    return conditions.stream().filter(c -> type.equals(c.getType())).findFirst();
  }

  public static boolean isTrue(List<Condition> conditions, String type) {
    return find(conditions, type).map(c -> TRUE.equals(c.getStatus())).orElse(false);
  }

  /**
   * Sets a condition, keeping its last transition time when the status does not change, as
   * Kubernetes conventions require.
   */
  public static void set(
      List<Condition> conditions,
      String type,
      String status,
      String reason,
      String message,
      Long observedGeneration) {
    Optional<Condition> existing = find(conditions, type);
    String transition =
        existing
            .filter(c -> status.equals(c.getStatus()))
            .map(Condition::getLastTransitionTime)
            .orElse(Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
    existing.ifPresent(conditions::remove);
    conditions.add(
        new ConditionBuilder()
            .withType(type)
            .withStatus(status)
            .withReason(reason)
            .withMessage(message == null ? "" : message)
            .withObservedGeneration(observedGeneration)
            .withLastTransitionTime(transition)
            .build());
    conditions.sort((a, b) -> a.getType().compareTo(b.getType()));
  }
}
