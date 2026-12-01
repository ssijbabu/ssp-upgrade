package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Phase;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan weeks 1 to 3: a cluster request in Git becomes a local cluster, joins OCM and gets its
 * add-ons (Ready); it is then scaled and upgraded by changing the same file; removing the file
 * deletes the cluster and everything SSP and OCM created for it.
 */
@Tag("nightly")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ClusterProvisioningIT {

  private static final String NAME = "e2e-dv";
  private static final String FILE = "clusters/" + NAME + ".yaml";

  private static LocalHub hub;
  private static KubernetesClient client;

  private static String request(String size, String version) {
    return """
    apiVersion: clusters.ssp.io/v1beta2
    kind: KubernetesCluster
    metadata:
      name: e2e-dv
    spec:
      type: local-small
      team: e2e
      environment: dv
      size: %s
      version: %s
    """
        .formatted(size, version);
  }

  @BeforeAll
  static void connect() {
    hub = new LocalHub();
    client = hub.client();
    assertThat(client.resources(ClusterType.class).withName("local-small").get())
        .as("ClusterType local-small from the platform fixture")
        .isNotNull();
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
  @Order(1)
  void directRequestsAreRefused() {
    KubernetesCluster kc =
        Serialization.unmarshal(
            request("small", "v1.36.1").replace("e2e-dv", "e2e-te").replace("dv\n", "te\n"),
            KubernetesCluster.class);
    assertThatThrownBy(() -> client.resource(kc).create())
        .isInstanceOf(KubernetesClientException.class)
        .hasMessageContaining("changed through Git");
  }

  @Test
  @Order(2)
  void requestFromGitBecomesAReadyCluster() {
    Instant start = Instant.now();
    hub.putFile("fleet", "np/" + FILE, request("small", "v1.36.1"), "e2e: request " + NAME);
    hub.reconcileNow(client, "fleet");

    await("KubernetesCluster applied by Flux")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .until(() -> cluster() != null);
    awaitPhase(Phase.Ready, Duration.ofMinutes(15));
    System.out.printf(
        "Git commit to Ready: %ds%n", Duration.between(start, Instant.now()).toSeconds());

    assertThat(capiCluster().getMetadata().getLabels())
        .containsEntry("ssp.io/cluster", NAME)
        .containsEntry("ssp.io/team", "e2e");
    assertThat(cluster().getStatus().getKubernetesVersion()).isEqualTo("v1.36.1");
  }

  @Test
  @Order(3)
  void clusterIsRegisteredWithOcmInItsTeamSet() {
    GenericKubernetesResource mc = managedCluster();
    assertThat(mc).isNotNull();
    assertThat(mc.getMetadata().getLabels())
        .containsEntry("cluster.open-cluster-management.io/clusterset", "team-e2e")
        .containsEntry("ssp.io/managed", "true");
    assertThat(
            client
                .genericKubernetesResources(
                    "cluster.open-cluster-management.io/v1beta2", "ManagedClusterSet")
                .withName("team-e2e")
                .get())
        .isNotNull();
    assertThat(
            client
                .genericKubernetesResources(
                    "addon.open-cluster-management.io/v1alpha1", "ManagedClusterAddOn")
                .inNamespace(NAME)
                .withName("ssp-baseline")
                .get())
        .as("the type's add-on placed on the cluster")
        .isNotNull();
  }

  @Test
  @Order(4)
  void scaleFromSmallToMedium() {
    hub.putFile("fleet", "np/" + FILE, request("medium", "v1.36.1"), "e2e: scale " + NAME);
    hub.reconcileNow(client, "fleet");

    await("three workers ready")
        .atMost(Duration.ofMinutes(10))
        .pollInterval(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          var s = cluster().getStatus();
          assertThat(s.getWorkers().getDesired()).isEqualTo(3);
          assertThat(s.getWorkers().getReady()).isEqualTo(3);
          assertThat(s.getPhase()).as("phase (message: %s)", s.getMessage()).isEqualTo(Phase.Ready);
        });
  }

  @Test
  @Order(5)
  void upgradeToTheNextAllowedVersion() {
    hub.putFile("fleet", "np/" + FILE, request("medium", "v1.36.4"), "e2e: upgrade " + NAME);
    hub.reconcileNow(client, "fleet");

    await("every node on v1.36.4")
        .atMost(Duration.ofMinutes(20))
        .pollInterval(Duration.ofSeconds(15))
        .untilAsserted(() -> {
          var s = cluster().getStatus();
          assertThat(s.getKubernetesVersion())
              .as("message: %s", s.getMessage())
              .isEqualTo("v1.36.4");
          assertThat(s.getPhase()).isEqualTo(Phase.Ready);
        });
  }

  @Test
  @Order(6)
  void removingTheRequestFromGitDeletesEverything() throws Exception {
    hub.deleteFile("fleet", "np/" + FILE, "e2e: remove " + NAME);
    hub.reconcileNow(client, "fleet");

    await("cluster, Cluster API objects, ManagedCluster and namespace deleted")
        .atMost(Duration.ofMinutes(10))
        .pollInterval(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          assertThat(cluster()).isNull();
          assertThat(capiCluster()).isNull();
          assertThat(managedCluster()).isNull();
          assertThat(client.namespaces().withName(NAME).get()).isNull();
        });
    assertThat(dockerContainers()).as("containers of the local cluster").isEmpty();
  }

  private static void awaitPhase(Phase phase, Duration timeout) {
    await("phase " + phase)
        .atMost(timeout)
        .pollInterval(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          KubernetesCluster kc = cluster();
          assertThat(kc.getStatus()).isNotNull();
          assertThat(kc.getStatus().getPhase())
              .as("phase (message: %s)", kc.getStatus().getMessage())
              .isEqualTo(phase);
        });
  }

  private static KubernetesCluster cluster() {
    return client.resources(KubernetesCluster.class).withName(NAME).get();
  }

  private static GenericKubernetesResource capiCluster() {
    return client
        .genericKubernetesResources("cluster.x-k8s.io/v1beta2", "Cluster")
        .inNamespace(NAME)
        .withName(NAME)
        .get();
  }

  private static GenericKubernetesResource managedCluster() {
    return client
        .genericKubernetesResources("cluster.open-cluster-management.io/v1", "ManagedCluster")
        .withName(NAME)
        .get();
  }

  /** Docker containers the Docker provider created for the cluster (named after it). */
  private static String dockerContainers() throws IOException, InterruptedException {
    Process p =
        new ProcessBuilder(
                "docker", "ps", "-a", "--format", "{{.Names}}", "--filter", "name=" + NAME)
            .redirectErrorStream(true)
            .start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    p.waitFor();
    return out;
  }
}
