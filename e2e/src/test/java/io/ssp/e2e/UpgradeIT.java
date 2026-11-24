package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 14 (day 69): restarting SSP (as an upgrade does) re-renders every binding but changes
 * only those whose render changed. Every ManifestWorkReplicaSet keeps its generation.
 * hack/upgrade-check.sh does the same around a real image change.
 */
@Tag("upgrade")
class UpgradeIT {

  static final LocalHub hub = new LocalHub();

  static Map<String, Long> generations(KubernetesClient c) {
    Map<String, Long> out = new TreeMap<>();
    for (GenericKubernetesResource r :
        c.genericKubernetesResources(
                "work.open-cluster-management.io/v1alpha1", "ManifestWorkReplicaSet")
            .inAnyNamespace()
            .list()
            .getItems()) {
      if (r.getMetadata().getNamespace().startsWith("app-")) {
        out.put(
            r.getMetadata().getNamespace() + "/" + r.getMetadata().getName(),
            r.getMetadata().getGeneration());
      }
    }
    return out;
  }

  @Test
  void aRestartChangesNoDelivery() {
    try (KubernetesClient c = hub.client()) {
      Map<String, Long> before = generations(c);
      c.apps()
          .deployments()
          .inNamespace("ssp-system")
          .withName("ssp-controllers")
          .edit(d -> {
            var meta = d.getSpec().getTemplate().getMetadata();
            Map<String, String> a =
                meta.getAnnotations() == null
                    ? new TreeMap<>()
                    : new TreeMap<>(meta.getAnnotations());
            a.put("kubectl.kubernetes.io/restartedAt", Instant.now().toString());
            meta.setAnnotations(a);
            return d;
          });
      await("SSP restarted")
          .atMost(Duration.ofMinutes(5))
          .pollInterval(Duration.ofSeconds(5))
          .until(() -> {
            var d =
                c.apps().deployments().inNamespace("ssp-system").withName("ssp-controllers").get();
            return d.getStatus().getUpdatedReplicas() != null
                && d.getStatus().getUpdatedReplicas().equals(d.getSpec().getReplicas())
                && d.getStatus().getUnavailableReplicas() == null;
          });
      // Give every binding time to be reconciled at least once (their resync is shorter).
      await().pollDelay(Duration.ofSeconds(90)).atMost(Duration.ofMinutes(2)).until(() -> true);
      assertThat(generations(c)).isEqualTo(before);
    }
  }
}
