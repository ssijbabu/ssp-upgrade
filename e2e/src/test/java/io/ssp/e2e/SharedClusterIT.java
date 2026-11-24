package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.ServiceBuilder;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReview;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReviewBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 24: two teams share shared-te and cannot reach each other. On the cluster their pods
 * cannot talk across namespaces and each application's executor can write only its own namespace;
 * on the hub each team reads only its own application.
 */
@Tag("pr")
class SharedClusterIT {

  static final String A = "e2e-shared-a";
  static final String B = "e2e-shared-b";
  static final String CLUSTER = "shared-te";

  static LocalHub hub;
  static KubernetesClient client;

  static String application(String name, String team) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: Application
    metadata: {name: %s}
    spec:
      owner: {team: %s, groups: [sg-%s]}
      clusterSets: [shared-te]
    """
        .formatted(name, team, team);
  }

  @BeforeAll
  static void twoTeams() {
    hub = new LocalHub();
    client = hub.client();
    hub.putFile("fleet-np", "applications/" + A + ".yaml", application(A, "payments"), "e2e: " + A);
    hub.putFile(
        "fleet-np", "applications/" + B + ".yaml", application(B, "logistics"), "e2e: " + B);
    hub.reconcileNow(client, "fleet-np");
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      await("both namespaces on " + CLUSTER)
          .atMost(Duration.ofMinutes(5))
          .pollInterval(Duration.ofSeconds(5))
          .until(() ->
              c.namespaces().withName(A).get() != null && c.namespaces().withName(B).get() != null);
    }
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    hub.deleteFile("fleet-np", "applications/" + A + ".yaml", "e2e: remove");
    hub.deleteFile("fleet-np", "applications/" + B + ".yaml", "e2e: remove");
    hub.reconcileNow(client, "fleet-np");
    await()
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() ->
            client.namespaces().withName("app-" + A).get() == null
                && client.namespaces().withName("app-" + B).get() == null);
    client.close();
  }

  static Pod pod(String ns, String name, String image, List<String> command) {
    PodBuilder b =
        new PodBuilder()
            .withNewMetadata()
            .withName(name)
            .withNamespace(ns)
            .withLabels(Map.of("ssp.io/application", ns, "ssp.io/component", name, "app", name))
            .endMetadata();
    var spec = b.withNewSpec().withRestartPolicy(command == null ? "Always" : "Never");
    var container = spec.addNewContainer().withName("c").withImage(image);
    if (command != null) {
      container.withCommand(command);
    }
    return container
        .withNewSecurityContext()
        .withAllowPrivilegeEscalation(false)
        .withRunAsNonRoot(true)
        .withRunAsUser(65534L)
        .withNewCapabilities()
        .addToDrop("ALL")
        .endCapabilities()
        .withNewSeccompProfile()
        .withType("RuntimeDefault")
        .endSeccompProfile()
        .endSecurityContext()
        .endContainer()
        .endSpec()
        .build();
  }

  static String phase(KubernetesClient c, String ns, String name) {
    Pod p = c.pods().inNamespace(ns).withName(name).get();
    return p == null || p.getStatus() == null ? "" : String.valueOf(p.getStatus().getPhase());
  }

  @Test
  void podsOfOneTeamCannotReachTheOthers() {
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      c.resource(pod(B, "web", "nginxinc/nginx-unprivileged:1.29-alpine", null)).create();
      c.resource(
              new ServiceBuilder()
                  .withNewMetadata()
                  .withName("web")
                  .withNamespace(B)
                  .endMetadata()
                  .withNewSpec()
                  .withSelector(Map.of("app", "web"))
                  .addNewPort()
                  .withPort(8080)
                  .endPort()
                  .endSpec()
                  .build())
          .create();
      await().atMost(Duration.ofMinutes(3)).until(() -> "Running".equals(phase(c, B, "web")));
      String url = "http://web." + B + ".svc.cluster.local:8080/";
      c.resource(
              pod(
                  B,
                  "same-team",
                  "busybox:1.37",
                  List.of("wget", "-q", "-T", "5", "-O", "/dev/null", url)))
          .create();
      c.resource(
              pod(
                  A,
                  "other-team",
                  "busybox:1.37",
                  List.of("wget", "-q", "-T", "5", "-O", "/dev/null", url)))
          .create();
      await()
          .atMost(Duration.ofMinutes(3))
          .until(() ->
              phase(c, B, "same-team").matches("Succeeded|Failed")
                  && phase(c, A, "other-team").matches("Succeeded|Failed"));
      assertThat(phase(c, B, "same-team")).as("inside the application").isEqualTo("Succeeded");
      assertThat(phase(c, A, "other-team")).as("from the other team").isEqualTo("Failed");
    }
  }

  @Test
  void eachExecutorWritesOnlyItsOwnNamespace() {
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      assertThat(
              allowed(
                  c,
                  "system:serviceaccount:" + A + ":ssp-app-" + A,
                  A,
                  "apps",
                  "deployments",
                  "create"))
          .isTrue();
      assertThat(
              allowed(
                  c,
                  "system:serviceaccount:" + A + ":ssp-app-" + A,
                  B,
                  "apps",
                  "deployments",
                  "create"))
          .isFalse();
      assertThat(
              allowed(c, "system:serviceaccount:" + A + ":ssp-app-" + A, B, "", "secrets", "get"))
          .isFalse();
    }
  }

  @Test
  void eachTeamReadsOnlyItsOwnApplicationOnTheHub() {
    assertThat(allowedGroup(client, "sg-payments", "app-" + A)).isTrue();
    assertThat(allowedGroup(client, "sg-payments", "app-" + B)).isFalse();
    assertThat(allowedGroup(client, "sg-logistics", "app-" + A)).isFalse();
  }

  static boolean allowed(
      KubernetesClient c, String user, String ns, String group, String resource, String verb) {
    SubjectAccessReview r =
        c.resource(
                new SubjectAccessReviewBuilder()
                    .withNewSpec()
                    .withUser(user)
                    .withNewResourceAttributes()
                    .withNamespace(ns)
                    .withGroup(group)
                    .withResource(resource)
                    .withVerb(verb)
                    .endResourceAttributes()
                    .endSpec()
                    .build())
            .create();
    return Boolean.TRUE.equals(r.getStatus().getAllowed());
  }

  static boolean allowedGroup(KubernetesClient c, String group, String ns) {
    SubjectAccessReview r =
        c.resource(
                new SubjectAccessReviewBuilder()
                    .withNewSpec()
                    .withUser("someone")
                    .withGroups(group)
                    .withNewResourceAttributes()
                    .withNamespace(ns)
                    .withGroup("ssp.io")
                    .withResource("releasebindings")
                    .withVerb("get")
                    .endResourceAttributes()
                    .endSpec()
                    .build())
            .create();
    return Boolean.TRUE.equals(r.getStatus().getAllowed());
  }
}
