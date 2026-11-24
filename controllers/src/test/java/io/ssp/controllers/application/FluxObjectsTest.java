package io.ssp.controllers.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FluxObjectsTest {

  private static GenericKubernetesResource kustomization(String ready, String lastApplied) {
    return kustomization(ready, "Progressing", lastApplied);
  }

  private static GenericKubernetesResource kustomization(
      String ready, String reason, String lastApplied) {
    GenericKubernetesResource k = new GenericKubernetesResource();
    Map<String, Object> status =
        new java.util.HashMap<>(
            Map.of(
                "conditions",
                List.of(
                    Map.of(
                        "type",
                        "Ready",
                        "status",
                        ready,
                        "reason",
                        reason,
                        "message",
                        "Reconciliation in progress"))));
    if (lastApplied != null) {
      status.put("lastAppliedRevision", lastApplied);
    }
    k.setAdditionalProperty("status", status);
    return k;
  }

  @Test
  void aRerunOfAnAppliedKustomizationIsNotAProblem() {
    GenericKubernetesResource rerun = kustomization("Unknown", "main@sha1:abc");
    assertThat(FluxObjects.reapplying(rerun, FluxObjects.ready(rerun))).isTrue();
  }

  @Test
  void waitingForTheKustomizationItDependsOnIsNotAProblemOnceApplied() {
    GenericKubernetesResource waiting =
        kustomization("False", "DependencyNotReady", "main@sha1:abc");
    assertThat(FluxObjects.reapplying(waiting, FluxObjects.ready(waiting))).isTrue();
    GenericKubernetesResource never = kustomization("False", "DependencyNotReady", null);
    assertThat(FluxObjects.reapplying(never, FluxObjects.ready(never))).isFalse();
  }

  @Test
  void aFirstRunOrAFailureIsNotAReRun() {
    GenericKubernetesResource first = kustomization("Unknown", null);
    assertThat(FluxObjects.reapplying(first, FluxObjects.ready(first))).isFalse();
    GenericKubernetesResource failed = kustomization("False", "BuildFailed", "main@sha1:abc");
    assertThat(FluxObjects.reapplying(failed, FluxObjects.ready(failed))).isFalse();
  }
}
