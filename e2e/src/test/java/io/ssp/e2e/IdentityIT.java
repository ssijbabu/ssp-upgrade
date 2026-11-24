package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.batch.v1.JobBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 11 exit check: SPIRE issues SVIDs on every cluster, and every cluster refuses an image
 * from the SSP registry that no SSP build signed. (That signed images are admitted is BuildIT: its
 * builds sign, and their images run in dv.) The no-Secrets check runs after every class ({@link
 * NoSecretsCheck}).
 */
@Tag("pr")
class IdentityIT {

  static final String NS = "e2e-identity";
  static final String TRUST_DOMAIN = "np.ssp.internal";
  static final String UNSIGNED = "e2e-identity/unsigned";
  static final String CRANE = "gcr.io/go-containerregistry/crane:v0.22.1";

  static final LocalHub hub = new LocalHub();

  @BeforeAll
  static void namespaces() {
    for (String cluster : hub.clusters()) {
      try (KubernetesClient c = hub.cluster(cluster)) {
        c.resource(
                new NamespaceBuilder()
                    .withNewMetadata()
                    .withName(NS)
                    // As on every application namespace: images are checked here.
                    .withLabels(Map.of("policy.sigstore.dev/include", "true"))
                    .endMetadata()
                    .build())
            .serverSideApply();
      }
    }
  }

  @AfterAll
  static void cleanUp() {
    for (String cluster : hub.clusters()) {
      try (KubernetesClient c = hub.cluster(cluster)) {
        c.namespaces().withName(NS).delete();
      }
    }
  }

  @Test
  void everyClusterIssuesSvids() {
    for (String cluster : hub.clusters()) {
      try (KubernetesClient c = hub.cluster(cluster)) {
        c.pods().inNamespace(NS).withName("svid").delete();
        await()
            .atMost(Duration.ofSeconds(30))
            .until(() -> c.pods().inNamespace(NS).withName("svid").get() == null);
        c.resource(svidPod()).create();
        await("SVID on " + cluster)
            .atMost(Duration.ofMinutes(3))
            .pollInterval(Duration.ofSeconds(3))
            .until(() -> phase(c, "svid").matches("Succeeded|Failed"));
        assertThat(c.pods().inNamespace(NS).withName("svid").getLog())
            .as(cluster)
            .contains("spiffe://" + TRUST_DOMAIN + "/ns/" + NS + "/sa/default");
      }
    }
  }

  @Test
  void everyClusterRefusesAnUnsignedImageFromTheRegistry() {
    String digest = pushUnsignedImage();
    for (String cluster : hub.clusters()) {
      try (KubernetesClient c = hub.cluster(cluster)) {
        assertThatThrownBy(() ->
                c.resource(pod("unsigned", "localhost:5000/" + UNSIGNED + "@" + digest)).create())
            .as(cluster)
            .isInstanceOf(KubernetesClientException.class)
            .hasMessageContaining("policy.sigstore.dev")
            .hasMessageContaining("no signatures found");
      }
    }
  }

  @Test
  void imagesFromOutsideTheRegistryAreOnlyWarnedAbout() {
    try (KubernetesClient c = hub.cluster(hub.clusters().getFirst())) {
      c.pods().inNamespace(NS).withName("public").delete();
      await()
          .atMost(Duration.ofSeconds(30))
          .until(() -> c.pods().inNamespace(NS).withName("public").get() == null);
      c.resource(pod("public", "busybox:1.37")).create();
      c.pods().inNamespace(NS).withName("public").delete();
    }
  }

  /** Copies a public image into the registry without signing it; returns its digest. */
  static String pushUnsignedImage() {
    String target = "registry.ssp-registry.svc.cluster.local:5000/" + UNSIGNED + ":1";
    try (KubernetesClient c = hub.client()) {
      c.batch().v1().jobs().inNamespace("ssp-registry").withName("e2e-unsigned").delete();
      await()
          .atMost(Duration.ofSeconds(60))
          .until(() ->
              c.pods()
                  .inNamespace("ssp-registry")
                  .withLabel("job-name", "e2e-unsigned")
                  .list()
                  .getItems()
                  .isEmpty());
      Job job =
          new JobBuilder()
              .withNewMetadata()
              .withName("e2e-unsigned")
              .withNamespace("ssp-registry")
              .endMetadata()
              .withNewSpec()
              .withBackoffLimit(2)
              .withTtlSecondsAfterFinished(600)
              .withNewTemplate()
              .withNewSpec()
              .withRestartPolicy("Never")
              .addNewInitContainer()
              .withName("copy")
              .withImage(CRANE)
              .withArgs("copy", "--insecure", "busybox:1.37", target)
              .endInitContainer()
              .addNewContainer()
              .withName("digest")
              .withImage(CRANE)
              .withArgs("digest", "--insecure", target)
              .endContainer()
              .endSpec()
              .endTemplate()
              .endSpec()
              .build();
      c.resource(job).create();
      await("unsigned image pushed")
          .atMost(Duration.ofMinutes(3))
          .pollInterval(Duration.ofSeconds(3))
          .until(() -> {
            Job j =
                c.batch().v1().jobs().inNamespace("ssp-registry").withName("e2e-unsigned").get();
            return j.getStatus() != null
                && j.getStatus().getSucceeded() != null
                && j.getStatus().getSucceeded() > 0;
          });
      String log =
          c.batch().v1().jobs().inNamespace("ssp-registry").withName("e2e-unsigned").getLog();
      Matcher m = Pattern.compile("sha256:[0-9a-f]{64}").matcher(log);
      assertThat(m.find()).as(log).isTrue();
      return m.group();
    }
  }

  static String phase(KubernetesClient c, String name) {
    Pod p = c.pods().inNamespace(NS).withName(name).get();
    return p == null || p.getStatus() == null || p.getStatus().getPhase() == null
        ? ""
        : p.getStatus().getPhase();
  }

  /** Fetches its X.509-SVID through the SPIFFE CSI driver, as an application would. */
  static Pod svidPod() {
    return new PodBuilder()
        .withNewMetadata()
        .withName("svid")
        .withNamespace(NS)
        .endMetadata()
        .withNewSpec()
        .withRestartPolicy("Never")
        // SPIRE registers the pod a few seconds after it is created; workloads retry, the CLI does
        // not.
        .addNewInitContainer()
        .withName("wait-for-entry")
        .withImage("busybox:1.37")
        .withCommand("sleep", "20")
        .endInitContainer()
        .addNewContainer()
        .withName("fetch")
        .withImage("ghcr.io/spiffe/spire-agent:1.16.0")
        .withCommand(
            "/opt/spire/bin/spire-agent",
            "api",
            "fetch",
            "x509",
            "-socketPath",
            "/spiffe-workload-api/spire-agent.sock")
        .addNewVolumeMount()
        .withName("spiffe")
        .withMountPath("/spiffe-workload-api")
        .withReadOnly(true)
        .endVolumeMount()
        .endContainer()
        .addNewVolume()
        .withName("spiffe")
        .withNewCsi()
        .withDriver("csi.spiffe.io")
        .withReadOnly(true)
        .endCsi()
        .endVolume()
        .endSpec()
        .build();
  }

  static Pod pod(String name, String image) {
    return new PodBuilder()
        .withNewMetadata()
        .withName(name)
        .withNamespace(NS)
        .endMetadata()
        .withNewSpec()
        .withRestartPolicy("Never")
        .addNewContainer()
        .withName("main")
        .withImage(image)
        .withCommand("true")
        .endContainer()
        .endSpec()
        .build();
  }
}
