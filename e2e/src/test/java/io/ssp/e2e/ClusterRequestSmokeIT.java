package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Phase;
import io.ssp.modules.clusters.api.KubernetesCluster;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The cluster-request smoke test for every pull request (plan week 6, day 29): a request committed
 * to fleet (np/) is accepted and SSP starts provisioning it with Cluster API; removing the file
 * removes everything. It does not wait for Ready (that is ClusterProvisioningIT, nightly).
 */
@Tag("pr")
class ClusterRequestSmokeIT {

  static final String NAME = "e2e-dv-smoke";
  static final String FILE = "clusters/" + NAME + ".yaml";
  static final ResourceDefinitionContext CAPI_CLUSTERS =
      new ResourceDefinitionContext.Builder()
          .withGroup("cluster.x-k8s.io")
          .withVersion("v1beta2")
          .withKind("Cluster")
          .withPlural("clusters")
          .withNamespaced(true)
          .build();

  private static LocalHub hub;
  private static KubernetesClient client;

  @BeforeAll
  static void connect() {
    hub = new LocalHub();
    client = hub.client();
  }

  @AfterAll
  static void cleanUp() {
    if (hub != null) {
      hub.deleteFile("fleet", "np/" + FILE, "e2e: remove " + NAME);
    }
    if (client != null) {
      client.close();
    }
  }

  @Test
  void aRequestFromGitStartsProvisioningAndItsRemovalCleansUp() {
    hub.putFile(
        "fleet",
        "np/" + FILE,
        """
        apiVersion: clusters.ssp.io/v1beta2
        kind: KubernetesCluster
        metadata:
          name: e2e-dv-smoke
        spec: {type: local-small, team: e2e, environment: dv, size: small, version: v1.36.1}
        """,
        "e2e: smoke request " + NAME);
    hub.reconcileNow(client, "fleet");

    await("provisioning started")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          KubernetesCluster c = client.resources(KubernetesCluster.class).withName(NAME).get();
          assertThat(c).isNotNull();
          assertThat(c.getStatus()).isNotNull();
          assertThat(c.getStatus().getPhase())
              .isIn(Phase.Provisioning, Phase.Registering, Phase.Ready);
          assertThat(
                  client
                      .genericKubernetesResources(CAPI_CLUSTERS)
                      .inNamespace(NAME)
                      .withName(NAME)
                      .get())
              .isNotNull();
        });

    hub.deleteFile("fleet", "np/" + FILE, "e2e: remove " + NAME);
    hub.reconcileNow(client, "fleet");
    await("request, Cluster API cluster and namespace removed")
        .atMost(Duration.ofMinutes(10))
        .pollInterval(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          assertThat(client.resources(KubernetesCluster.class).withName(NAME).get()).isNull();
          assertThat(client.namespaces().withName(NAME).get()).isNull();
        });
  }
}
