package io.ssp.controllers.release;

import io.ssp.api.v1alpha1.ReleaseBindingStatus.ClusterState;
import java.util.List;
import java.util.Map;

/**
 * One cluster's health for a binding (plan week 8), from its {@code ManifestWork}: the work's
 * conditions, the status feedback of each Deployment (OCM's well-known status plus SSP's JSON
 * paths), and whether the cluster is reachable at all.
 *
 * <ul>
 *   <li><b>Unknown</b>: the cluster is not available in OCM, so its last report may be stale;
 *   <li><b>NotApplied</b>: the work agent could not apply an object (its message says why);
 *   <li><b>Degraded</b>: the work reports Degraded, or a Deployment is not available or its rollout
 *       failed (ProgressDeadlineExceeded);
 *   <li><b>Progressing</b>: not reported yet, or a rollout is under way (old generation, updated or
 *       available replicas below the desired count);
 *   <li><b>Available</b>: everything applied and every Deployment fully rolled out.
 * </ul>
 */
public final class ClusterHealth {

  public static final String AVAILABLE = "Available";
  public static final String PROGRESSING = "Progressing";
  public static final String DEGRADED = "Degraded";
  public static final String NOT_APPLIED = "NotApplied";
  public static final String UNKNOWN = "Unknown";

  private ClusterHealth() {}

  /** Status feedback rules for a Deployment: the well-known status and these JSON paths. */
  public static List<Map<String, Object>> deploymentFeedback() {
    return List.of(
        Map.of("type", "WellKnownStatus"),
        Map.of(
            "type",
            "JSONPaths",
            "jsonPaths",
            List.of(
                Map.of("name", "desiredReplicas", "path", ".spec.replicas"),
                Map.of("name", "updatedReplicas", "path", ".status.updatedReplicas"),
                Map.of("name", "generation", "path", ".metadata.generation"),
                Map.of("name", "observedGeneration", "path", ".status.observedGeneration"),
                Map.of(
                    "name",
                    "availableCondition",
                    "path",
                    ".status.conditions[?(@.type==\"Available\")].status"),
                Map.of(
                    "name",
                    "progressingReason",
                    "path",
                    ".status.conditions[?(@.type==\"Progressing\")].reason"))));
  }

  /**
   * Condition rules for a Deployment (plan week 9): OCM's work agent sets the work's {@code
   * Progressing} from them, and a progressive rollout only moves to the next cluster once it is
   * False. Same notion of "rolled out" as {@link #evaluate}; {@code Degraded} when the rollout
   * failed.
   */
  public static List<Map<String, Object>> deploymentConditions() {
    String progressing =
        "!has(object.status) || !has(object.status.observedGeneration)"
            + " || object.status.observedGeneration < object.metadata.generation"
            + " || (has(object.spec.replicas) && (!has(object.status.updatedReplicas) || object.status.updatedReplicas < object.spec.replicas))"
            + " || (has(object.status.replicas) && object.status.replicas > (has(object.status.updatedReplicas) ? object.status.updatedReplicas : 0))"
            + " || (has(object.spec.replicas) && (!has(object.status.availableReplicas) || object.status.availableReplicas < object.spec.replicas))";
    String degraded =
        "has(object.status) && has(object.status.conditions)"
            + " && object.status.conditions.exists(c, c.type == 'Progressing' && c.reason == 'ProgressDeadlineExceeded')";
    return List.of(
        Map.of(
            "condition",
            "Progressing",
            "type",
            "CEL",
            "celExpressions",
            List.of(progressing),
            "message",
            "the Deployment is rolling out"),
        Map.of(
            "condition",
            "Degraded",
            "type",
            "CEL",
            "celExpressions",
            List.of(degraded),
            "message",
            "the Deployment's rollout failed"));
  }

  /**
   * Fills {@code s} from a work's status. {@code reachable} is false when the cluster is not
   * available in OCM.
   */
  @SuppressWarnings("unchecked")
  public static void evaluate(ClusterState s, Map<String, Object> workStatus, boolean reachable) {
    String notApplied = null;
    boolean appliedReported = false;
    for (Object o : (List<Object>) workStatus.getOrDefault("conditions", List.of())) {
      Map<String, Object> c = (Map<String, Object>) o;
      boolean t = "True".equals(c.get("status"));
      switch (String.valueOf(c.get("type"))) {
        case "Applied" -> {
          appliedReported = true;
          s.applied = t;
          if (!t) {
            notApplied = String.valueOf(c.get("message"));
          }
        }
        case "Available" -> s.available = t;
        case "Degraded" -> s.degraded = t;
        default -> {}
      }
    }
    // Per manifest: a failed apply names the object.
    List<Object> manifests =
        (List<Object>)
            ((Map<String, Object>) workStatus.getOrDefault("resourceStatus", Map.of()))
                .getOrDefault("manifests", List.of());
    String deploymentProblem = null;
    String progressing = null;
    String replicaSummary = null;
    for (Object o : manifests) {
      Map<String, Object> m = (Map<String, Object>) o;
      Map<String, Object> meta = (Map<String, Object>) m.getOrDefault("resourceMeta", Map.of());
      String object = meta.get("kind") + " " + meta.get("name");
      for (Object co : (List<Object>) m.getOrDefault("conditions", List.of())) {
        Map<String, Object> c = (Map<String, Object>) co;
        if ("Applied".equals(c.get("type")) && !"True".equals(c.get("status"))) {
          notApplied = object + ": " + c.get("message");
        }
      }
      if (!"Deployment".equals(meta.get("kind"))) {
        continue;
      }
      Map<String, Object> values = values(m);
      if (values.isEmpty()) {
        progressing = object + ": not reported yet";
        continue;
      }
      long desired = number(values, "desiredReplicas", 1);
      long available = number(values, "AvailableReplicas", 0);
      long updated = number(values, "updatedReplicas", 0);
      long generation = number(values, "generation", 0);
      long observed = number(values, "observedGeneration", 0);
      // status.replicas counts old and new pods: more than the updated ones means old pods remain.
      long current = number(values, "Replicas", updated);
      replicaSummary = available + "/" + desired + " replicas available";
      if ("ProgressDeadlineExceeded".equals(values.get("progressingReason"))) {
        deploymentProblem =
            object + ": rollout failed (progress deadline exceeded), " + replicaSummary;
      } else if ("False".equals(values.get("availableCondition"))) {
        deploymentProblem = object + ": not available, " + replicaSummary;
      } else if (observed < generation
          || updated < desired
          || current > updated
          || available < updated
          || available < desired) {
        progressing =
            object + ": rolling out, " + updated + "/" + desired + " updated, " + replicaSummary;
      }
    }

    if (!reachable) {
      s.state = UNKNOWN;
      s.message =
          "cluster not reachable; last report: "
              + (replicaSummary != null ? replicaSummary : "none");
    } else if (notApplied != null) {
      s.state = NOT_APPLIED;
      s.message = notApplied;
    } else if (!appliedReported) {
      s.state = PROGRESSING;
      s.message = "not reported by the cluster yet";
    } else if (Boolean.TRUE.equals(s.degraded) || deploymentProblem != null) {
      s.state = DEGRADED;
      s.message = deploymentProblem != null ? deploymentProblem : "the work reports Degraded";
    } else if (progressing != null || !Boolean.TRUE.equals(s.available)) {
      s.state = PROGRESSING;
      s.message = progressing != null ? progressing : "objects are not available yet";
    } else {
      s.state = AVAILABLE;
      s.message = replicaSummary;
    }
    // "available" means fully up, for readers that look at the boolean only.
    s.available = AVAILABLE.equals(s.state);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> values(Map<String, Object> manifest) {
    Map<String, Object> out = new java.util.LinkedHashMap<>();
    Map<String, Object> fb =
        (Map<String, Object>) manifest.getOrDefault("statusFeedback", Map.of());
    for (Object v : (List<Object>) fb.getOrDefault("values", List.of())) {
      Map<String, Object> val = (Map<String, Object>) v;
      Map<String, Object> fv = (Map<String, Object>) val.getOrDefault("fieldValue", Map.of());
      Object x =
          fv.containsKey("integer")
              ? fv.get("integer")
              : fv.containsKey("string") ? fv.get("string") : fv.get("boolean");
      if (x != null) {
        out.put(String.valueOf(val.get("name")), x);
      }
    }
    return out;
  }

  private static long number(Map<String, Object> values, String name, long otherwise) {
    return values.get(name) instanceof Number n ? n.longValue() : otherwise;
  }
}
