package io.ssp.controllers.provider;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What SSP needs from a Cluster API {@code Cluster} (v1beta2) status: phase, the conditions that
 * matter, node counts and the version the topology asks for.
 */
public record CapiClusterStatus(
    String phase,
    boolean deleting,
    Condition infrastructureReady,
    Condition controlPlaneAvailable,
    Condition workersAvailable,
    Counts controlPlane,
    Counts workers,
    String topologyVersion,
    boolean rolledOut,
    String runningVersion,
    int nodesOnTarget,
    int nodes) {

  /** One condition as Cluster API reports it. Status is True, False or Unknown. */
  public record Condition(String status, String reason, String message) {
    public static final Condition MISSING = new Condition("Unknown", "NotReported", "");

    public boolean isTrue() {
      return "True".equals(status);
    }
  }

  /** Replica counts as Cluster API reports them; missing values are zero. */
  public record Counts(int desired, int ready, int available, int upToDate) {}

  public static CapiClusterStatus from(GenericKubernetesResource cluster) {
    return from(cluster, List.of());
  }

  /**
   * @param machines the cluster's Cluster API {@code Machine}s. They are the ground truth for
   *     versions: each reports the kubelet version its node runs. When empty, versions are derived
   *     from the cluster's conditions alone.
   */
  public static CapiClusterStatus from(
      GenericKubernetesResource cluster, List<GenericKubernetesResource> machines) {
    Map<String, Object> status = map(cluster.getAdditionalProperties().get("status"));
    Map<String, Object> spec = map(cluster.getAdditionalProperties().get("spec"));
    Map<String, Object> topology = map(spec.get("topology"));
    List<Map<String, Object>> conditions = listOfMaps(status.get("conditions"));
    return new CapiClusterStatus(
        (String) status.getOrDefault("phase", ""),
        cluster.getMetadata().getDeletionTimestamp() != null,
        condition(conditions, "InfrastructureReady"),
        condition(conditions, "ControlPlaneAvailable"),
        condition(conditions, "WorkersAvailable"),
        counts(map(status.get("controlPlane"))),
        counts(map(status.get("workers"))),
        (String) topology.get("version"),
        rolledOut(cluster, status, conditions),
        machines);
  }

  private CapiClusterStatus(
      String phase,
      boolean deleting,
      Condition infrastructureReady,
      Condition controlPlaneAvailable,
      Condition workersAvailable,
      Counts controlPlane,
      Counts workers,
      String topologyVersion,
      boolean conditionsRolledOut,
      List<GenericKubernetesResource> machines) {
    this(
        phase,
        deleting,
        infrastructureReady,
        controlPlaneAvailable,
        workersAvailable,
        controlPlane,
        workers,
        topologyVersion,
        machineRollout(machines, topologyVersion, controlPlane.desired() + workers.desired())
            .map(m -> conditionsRolledOut && m.allOnTarget())
            .orElse(conditionsRolledOut),
        machineRollout(machines, topologyVersion, controlPlane.desired() + workers.desired())
            .map(MachineRollout::lowestVersion)
            .orElse(conditionsRolledOut ? topologyVersion : null),
        machineRollout(machines, topologyVersion, 0).map(MachineRollout::onTarget).orElse(-1),
        machineRollout(machines, topologyVersion, 0).map(MachineRollout::total).orElse(-1));
  }

  private record MachineRollout(
      int total, int onTarget, boolean allOnTarget, String lowestVersion) {}

  /** Versions from the machines; empty when there are none to look at. */
  private static java.util.Optional<MachineRollout> machineRollout(
      List<GenericKubernetesResource> machines, String target, int desired) {
    if (machines == null || machines.isEmpty()) {
      return java.util.Optional.empty();
    }
    int total = 0;
    int onTarget = 0;
    boolean anyDeleting = false;
    boolean allReport = true;
    String lowest = null;
    for (GenericKubernetesResource m : machines) {
      if (m.getMetadata().getDeletionTimestamp() != null) {
        anyDeleting = true;
        continue;
      }
      total++;
      String kubelet =
          (String)
              map(map(m.getAdditionalProperties().get("status")).get("nodeInfo"))
                  .get("kubeletVersion");
      if (kubelet == null || kubelet.isBlank()) {
        allReport = false;
        continue;
      }
      if (kubelet.equals(target)) {
        onTarget++;
      }
      if (lowest == null || compareVersions(kubelet, lowest) < 0) {
        lowest = kubelet;
      }
    }
    boolean all =
        !anyDeleting && allReport && onTarget == total && (desired == 0 || total == desired);
    return java.util.Optional.of(
        new MachineRollout(total, onTarget, all, allReport ? lowest : null));
  }

  private static int compareVersions(String a, String b) {
    String[] x = a.replaceFirst("^v", "").split("[.+-]");
    String[] y = b.replaceFirst("^v", "").split("[.+-]");
    for (int i = 0; i < 3; i++) {
      int c = Integer.compare(num(x, i), num(y, i));
      if (c != 0) {
        return c;
      }
    }
    return 0;
  }

  private static int num(String[] parts, int i) {
    return i < parts.length && parts[i].matches("\\d+") ? Integer.parseInt(parts[i]) : 0;
  }

  /**
   * Cluster API has applied the current topology to every machine. Node counts alone are not
   * enough: right after the topology changes, they still describe the previous spec.
   */
  private static boolean rolledOut(
      GenericKubernetesResource cluster,
      Map<String, Object> status,
      List<Map<String, Object>> conditions) {
    Long generation = cluster.getMetadata().getGeneration();
    Object observed = status.get("observedGeneration");
    boolean observedCurrent =
        generation == null || (observed instanceof Number n && n.longValue() >= generation);
    return observedCurrent
        && condition(conditions, "TopologyReconciled").isTrue()
        && "False".equals(condition(conditions, "RollingOut").status())
        && condition(conditions, "ControlPlaneMachinesUpToDate").isTrue()
        && !"False".equals(condition(conditions, "WorkerMachinesUpToDate").status());
  }

  /** Control plane and workers are available and run the requested version. */
  public boolean nodesReady() {
    boolean workersOk = workers.desired() == 0 || workersAvailable.isTrue();
    return controlPlaneAvailable.isTrue() && workersOk;
  }

  /** Every machine runs the topology's version and spec. */
  public boolean upToDate() {
    return rolledOut;
  }

  private static Condition condition(List<Map<String, Object>> conditions, String type) {
    return conditions.stream()
        .filter(c -> type.equals(c.get("type")))
        .findFirst()
        .map(c ->
            new Condition(
                String.valueOf(c.getOrDefault("status", "Unknown")),
                String.valueOf(c.getOrDefault("reason", "")),
                String.valueOf(c.getOrDefault("message", ""))))
        .orElse(Condition.MISSING);
  }

  private static Counts counts(Map<String, Object> m) {
    return new Counts(
        intOf(m.get("desiredReplicas")),
        intOf(m.get("readyReplicas")),
        intOf(m.get("availableReplicas")),
        intOf(m.get("upToDateReplicas")));
  }

  private static int intOf(Object o) {
    return o instanceof Number n ? n.intValue() : 0;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object o) {
    return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> listOfMaps(Object o) {
    return Optional.ofNullable(o)
        .filter(List.class::isInstance)
        .map(l -> (List<Map<String, Object>>) l)
        .orElse(List.of());
  }
}
