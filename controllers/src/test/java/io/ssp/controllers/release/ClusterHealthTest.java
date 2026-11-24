package io.ssp.controllers.release;

import static org.assertj.core.api.Assertions.assertThat;

import io.ssp.api.v1alpha1.ReleaseBindingStatus.ClusterState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClusterHealthTest {

  /** A work status with one Deployment's feedback, as OCM's work agent reports it. */
  static Map<String, Object> workStatus(
      long desired,
      long available,
      long updated,
      String availableCondition,
      String progressingReason) {
    return workStatus(desired, available, updated, updated, availableCondition, progressingReason);
  }

  /** {@code current}: all pods of the Deployment, old and new (status.replicas). */
  static Map<String, Object> workStatus(
      long desired,
      long available,
      long updated,
      long current,
      String availableCondition,
      String progressingReason) {
    List<Object> values = new ArrayList<>();
    values.add(
        Map.of("name", "Replicas", "fieldValue", Map.of("type", "Integer", "integer", current)));
    values.add(
        Map.of(
            "name",
            "desiredReplicas",
            "fieldValue",
            Map.of("type", "Integer", "integer", desired)));
    values.add(
        Map.of(
            "name",
            "AvailableReplicas",
            "fieldValue",
            Map.of("type", "Integer", "integer", available)));
    values.add(
        Map.of(
            "name",
            "updatedReplicas",
            "fieldValue",
            Map.of("type", "Integer", "integer", updated)));
    values.add(Map.of("name", "generation", "fieldValue", Map.of("type", "Integer", "integer", 3)));
    values.add(
        Map.of(
            "name", "observedGeneration", "fieldValue", Map.of("type", "Integer", "integer", 3)));
    if (availableCondition != null) {
      values.add(
          Map.of(
              "name",
              "availableCondition",
              "fieldValue",
              Map.of("type", "String", "string", availableCondition)));
    }
    if (progressingReason != null) {
      values.add(
          Map.of(
              "name",
              "progressingReason",
              "fieldValue",
              Map.of("type", "String", "string", progressingReason)));
    }
    Map<String, Object> st = new LinkedHashMap<>();
    st.put(
        "conditions",
        List.of(
            Map.of("type", "Applied", "status", "True"),
            Map.of("type", "Available", "status", "True")));
    st.put(
        "resourceStatus",
        Map.of(
            "manifests",
            List.of(
                Map.of(
                    "resourceMeta",
                    Map.of("kind", "Deployment", "name", "web"),
                    "conditions",
                    List.of(Map.of("type", "Applied", "status", "True")),
                    "statusFeedback",
                    Map.of("values", values)),
                Map.of(
                    "resourceMeta",
                    Map.of("kind", "Service", "name", "web"),
                    "conditions",
                    List.of(Map.of("type", "Applied", "status", "True"))))));
    return st;
  }

  private static ClusterState eval(Map<String, Object> st, boolean reachable) {
    ClusterState s = new ClusterState();
    s.name = "c";
    ClusterHealth.evaluate(s, st, reachable);
    return s;
  }

  @Test
  void availableWhenFullyRolledOut() {
    ClusterState s = eval(workStatus(2, 2, 2, "True", "NewReplicaSetAvailable"), true);
    assertThat(s.state).isEqualTo("Available");
    assertThat(s.message).isEqualTo("2/2 replicas available");
    assertThat(s.available).isTrue();
  }

  @Test
  void progressingWhileARolloutIsUnderWay() {
    ClusterState s = eval(workStatus(2, 2, 1, "True", "ReplicaSetUpdated"), true);
    assertThat(s.state).isEqualTo("Progressing");
    assertThat(s.message)
        .isEqualTo("Deployment web: rolling out, 1/2 updated, 2/2 replicas available");
    assertThat(s.available).isFalse();
  }

  @Test
  void degradedWhenTheDeploymentFailsOrIsUnavailable() {
    assertThat(eval(workStatus(2, 1, 2, "True", "ProgressDeadlineExceeded"), true).message)
        .isEqualTo(
            "Deployment web: rollout failed (progress deadline exceeded), 1/2 replicas available");
    ClusterState s = eval(workStatus(2, 0, 2, "False", null), true);
    assertThat(s.state).isEqualTo("Degraded");
    assertThat(s.message).isEqualTo("Deployment web: not available, 0/2 replicas available");
  }

  @Test
  void notAppliedNamesTheObject() {
    Map<String, Object> st = workStatus(1, 0, 0, null, null);
    st.put(
        "conditions", List.of(Map.of("type", "Applied", "status", "False", "message", "failed")));
    st.put(
        "resourceStatus",
        Map.of(
            "manifests",
            List.of(
                Map.of(
                    "resourceMeta",
                    Map.of("kind", "HTTPRoute", "name", "web"),
                    "conditions",
                    List.of(
                        Map.of(
                            "type",
                            "Applied",
                            "status",
                            "False",
                            "message",
                            "no matches for kind HTTPRoute"))))));
    ClusterState s = eval(st, true);
    assertThat(s.state).isEqualTo("NotApplied");
    assertThat(s.message).isEqualTo("HTTPRoute web: no matches for kind HTTPRoute");
  }

  @Test
  void unknownWhenTheClusterIsNotReachable() {
    ClusterState s = eval(workStatus(2, 2, 2, "True", null), false);
    assertThat(s.state).isEqualTo("Unknown");
    assertThat(s.message).isEqualTo("cluster not reachable; last report: 2/2 replicas available");
  }

  @Test
  void progressingBeforeTheClusterReports() {
    assertThat(eval(Map.of(), true).state).isEqualTo("Progressing");
  }

  @Test
  void aStuckRolloutWithTheOldPodStillServingIsNotAvailable() {
    // One desired replica: the new pod cannot start (bad image), the old one still serves.
    ClusterState s = eval(workStatus(1, 1, 1, 2, "True", "ReplicaSetUpdated"), true);
    assertThat(s.state).isEqualTo("Progressing");
    assertThat(s.message)
        .isEqualTo("Deployment web: rolling out, 1/1 updated, 1/1 replicas available");
  }

  @Test
  void duplicateWorksForOneClusterAreReportedOnceWithTheWorseState() {
    ClusterState a = eval(workStatus(1, 1, 1, "True", null), true);
    a.name = "payments-dv";
    ClusterState b = eval(workStatus(1, 1, 1, 2, "True", null), true);
    b.name = "payments-dv";
    ClusterState other = eval(workStatus(1, 1, 1, "True", null), true);
    other.name = "shared-te";
    var merged =
        ReleaseBindingReconciler.mergeByCluster(new java.util.ArrayList<>(List.of(a, other, b)));
    assertThat(merged)
        .extracting(s -> s.name + " " + s.state)
        .containsExactly("payments-dv Progressing", "shared-te Available");
    assertThat(merged.getFirst().message).endsWith("(2 works for this cluster: OCM duplicate)");
  }
}
