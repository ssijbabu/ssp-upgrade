package io.ssp.modules.clusters;

import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ObjectRef;
import io.ssp.api.v1alpha1.Phase;
import io.ssp.modules.clusters.api.CapiClusterStatus;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.KubernetesClusterStatus;
import io.ssp.modules.clusters.api.KubernetesClusterStatus.NodeCounts;
import java.util.List;

/**
 * Turns Cluster API status into {@link KubernetesClusterStatus}. Pure: no I/O.
 *
 * <p>A cluster whose nodes are ready stays in {@link Phase#Registering} until it is available in
 * OCM and its add-ons are healthy.
 */
public final class StatusCalculator {

  private StatusCalculator() {}

  /** Status while the Cluster API objects are being created or are not visible yet. */
  public static void pending(KubernetesCluster cluster, ObjectRef capiRef, String message) {
    KubernetesClusterStatus s = cluster.getStatus();
    Long gen = cluster.getMetadata().getGeneration();
    s.setObservedGeneration(gen);
    s.setClusterRef(capiRef);
    s.setPhase(Phase.Pending);
    s.setMessage(message);
    Conditions.set(s.getConditions(), Conditions.READY, Conditions.FALSE, "Pending", message, gen);
  }

  /** Status when the request cannot make progress until someone changes it. */
  public static void failed(KubernetesCluster cluster, String reason, String message) {
    KubernetesClusterStatus s = cluster.getStatus();
    Long gen = cluster.getMetadata().getGeneration();
    s.setObservedGeneration(gen);
    s.setPhase(Phase.Failed);
    s.setMessage(message);
    Conditions.set(s.getConditions(), Conditions.READY, Conditions.FALSE, reason, message, gen);
  }

  /** Status from Cluster API alone, before the cluster exists in OCM. */
  public static void fromCapi(
      KubernetesCluster cluster, ObjectRef capiRef, CapiClusterStatus capi) {
    compute(cluster, capiRef, capi, RegistrationStatus.NONE, List.of());
  }

  /**
   * Phase and conditions from Cluster API, OCM registration and add-on health. Ready means: nodes
   * ready, registered and available in OCM, and every add-on the type requires available.
   */
  public static void compute(
      KubernetesCluster cluster,
      ObjectRef capiRef,
      CapiClusterStatus capi,
      RegistrationStatus registration,
      List<String> requiredAddOns) {
    KubernetesClusterStatus s = cluster.getStatus();
    Long gen = cluster.getMetadata().getGeneration();
    s.setObservedGeneration(gen);
    s.setClusterRef(capiRef);
    s.setControlPlane(new NodeCounts(capi.controlPlane().desired(), capi.controlPlane().ready()));
    s.setWorkers(new NodeCounts(capi.workers().desired(), capi.workers().ready()));
    if (capi.runningVersion() != null) {
      // The lowest version any node runs: during an upgrade the old version until every node has
      // moved.
      s.setKubernetesVersion(capi.runningVersion());
    }

    copy(s, Conditions.INFRASTRUCTURE_READY, capi.infrastructureReady(), gen);
    copy(s, Conditions.CONTROL_PLANE_READY, capi.controlPlaneAvailable(), gen);
    if (capi.workers().desired() == 0) {
      Conditions.set(
          s.getConditions(), Conditions.WORKERS_READY, Conditions.TRUE, "NoWorkers", "", gen);
    } else {
      copy(s, Conditions.WORKERS_READY, capi.workersAvailable(), gen);
    }

    Phase phase;
    String message;
    boolean ready = false;
    if (capi.deleting()) {
      phase = Phase.Deleting;
      message = "Cluster API is deleting the cluster";
    } else if ("Failed".equals(capi.phase())) {
      phase = Phase.Failed;
      message = "Cluster API reports the cluster as failed";
    } else if (!capi.nodesReady()) {
      phase = Phase.Provisioning;
      message = provisioningMessage(capi);
    } else if (!registration.available()) {
      phase = Phase.Registering;
      message = registrationMessage(cluster, registration);
    } else {
      List<String> waiting = registration.unhealthyAddOns(requiredAddOns);
      if (!waiting.isEmpty()) {
        phase = Phase.Registering;
        message = "Joined OCM; waiting for add-ons: " + String.join(", ", waiting);
      } else {
        phase = Phase.Ready;
        ready = true;
        message =
            capi.upToDate()
                ? "Ready"
                : "Ready; rolling to " + capi.topologyVersion() + rollingProgress(capi);
      }
    }

    if (registration.available()) {
      Conditions.set(
          s.getConditions(), Conditions.REGISTERED, Conditions.TRUE, "Available", "", gen);
    } else {
      Conditions.set(
          s.getConditions(),
          Conditions.REGISTERED,
          registration.exists() ? Conditions.FALSE : Conditions.UNKNOWN,
          !cluster.getSpec().accepted()
              ? AWAITING_ACCEPTANCE
              : registration.exists() ? "NotAvailable" : "NotCreated",
          registrationMessage(cluster, registration),
          gen);
    }
    List<String> unhealthy = registration.unhealthyAddOns(requiredAddOns);
    Conditions.set(
        s.getConditions(),
        Conditions.ADD_ONS_HEALTHY,
        unhealthy.isEmpty() ? Conditions.TRUE : Conditions.FALSE,
        unhealthy.isEmpty() ? "AllAvailable" : "NotAvailable",
        unhealthy.isEmpty() ? "" : "not available: " + String.join(", ", unhealthy),
        gen);

    s.setPhase(phase);
    s.setMessage(message);
    Conditions.set(
        s.getConditions(),
        Conditions.READY,
        ready ? Conditions.TRUE : Conditions.FALSE,
        ready ? "Ready" : phase.name(),
        message,
        gen);
  }

  private static String rollingProgress(CapiClusterStatus capi) {
    if (capi.nodes() >= 0) {
      return " (" + capi.nodesOnTarget() + "/" + capi.nodes() + " nodes on it)";
    }
    return " ("
        + (capi.controlPlane().upToDate() + capi.workers().upToDate())
        + "/"
        + (capi.controlPlane().desired() + capi.workers().desired())
        + " nodes up to date)";
  }

  /** Reason of the Registered condition while the pull request that accepts the cluster is open. */
  public static final String AWAITING_ACCEPTANCE = "AwaitingAcceptance";

  private static String registrationMessage(KubernetesCluster cluster, RegistrationStatus r) {
    if (!cluster.getSpec().accepted()) {
      return "Nodes are ready; waiting for acceptance: merge a pull request that sets"
          + " spec.accepted: true in clusters/"
          + cluster.getMetadata().getName()
          + ".yaml";
    }
    if (!r.exists()) {
      return "Nodes are ready; registering with OCM";
    }
    if ("False".equals(r.importStatus()) && !r.importReason().isBlank()) {
      return "OCM import failed (" + r.importReason() + "): " + firstLine(r.importMessage());
    }
    if (!r.joined()) {
      return "Nodes are ready; waiting for the klusterlet to join OCM";
    }
    return "Joined OCM; waiting for the cluster to report available";
  }

  private static String firstLine(String s) {
    String t = s == null ? "" : s.strip();
    int nl = t.indexOf('\n');
    String line = nl < 0 ? t : t.substring(0, nl);
    return line.length() > 200 ? line.substring(0, 200) + "..." : line;
  }

  private static String provisioningMessage(CapiClusterStatus capi) {
    if (!capi.infrastructureReady().isTrue()) {
      return "Creating infrastructure" + because(capi.infrastructureReady());
    }
    if (!capi.controlPlaneAvailable().isTrue()) {
      String counts =
          "Control plane "
              + capi.controlPlane().ready()
              + "/"
              + capi.controlPlane().desired()
              + " ready";
      // Unknown means Cluster API cannot check the control plane, even if its nodes are up.
      return "Unknown".equals(capi.controlPlaneAvailable().status())
          ? counts + ", but Cluster API cannot check it" + because(capi.controlPlaneAvailable())
          : counts + because(capi.controlPlaneAvailable());
    }
    return "Workers "
        + capi.workers().ready()
        + "/"
        + capi.workers().desired()
        + " ready"
        + because(capi.workersAvailable());
  }

  /** Cluster API's reason, when it gives one, for example " (InspectionFailed)". */
  private static String because(CapiClusterStatus.Condition c) {
    return c.reason() == null || c.reason().isBlank() || "NotReported".equals(c.reason())
        ? ""
        : " (" + c.reason() + ")";
  }

  private static void copy(
      KubernetesClusterStatus s, String type, CapiClusterStatus.Condition c, Long gen) {
    String status =
        switch (c.status()) {
          case "True" -> Conditions.TRUE;
          case "False" -> Conditions.FALSE;
          default -> Conditions.UNKNOWN;
        };
    String reason = c.reason() == null || c.reason().isBlank() ? "NotReported" : c.reason();
    Conditions.set(s.getConditions(), type, status, reason, c.message(), gen);
  }
}
