package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.Workload;
import io.ssp.modules.build.api.BuildRun;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan week 10 exit check on the local hub with the build cluster (np-build): push to main, build
 * on the build cluster, digest back through status feedback, new release in dv. A push that does
 * not change the source builds the same digest and makes no release; the cache makes later builds
 * faster.
 */
@Tag("builds")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BuildIT {

  static final String APP = "e2e-build";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";
  static final String PAGE = "web/index.html";

  /** This run's value in the build's slow layer, so that its first build starts cold. */
  static final String RUN = Long.toString(System.currentTimeMillis(), 36);

  private static LocalHub hub;
  private static KubernetesClient client;
  private static long coldSeconds;

  @BeforeAll
  static void setUp() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(
        APP,
        "web/Dockerfile",
        // The RUN step stands in for slow dependency installs: it comes before the page, so a page
        // change keeps its cache key and the second build takes it from the cache.
        "FROM nginxinc/nginx-unprivileged:1.29-alpine\n"
            // The run's own value: the registry keeps the cache between runs, and the first
            // build of a run must not find this layer there.
            + "RUN sleep 25 && echo "
            + RUN
            + " > /tmp/dependencies\n"
            + "COPY index.html /usr/share/nginx/html/index.html\n",
        "web: Dockerfile");
    hub.putFile(APP, PAGE, "<p>version 1</p>\n", "web: page v1");
    hub.putFile(
        APP,
        "deploy/components/web.yaml",
        """
        apiVersion: ssp.io/v1alpha1
        kind: Component
        metadata: {name: web}
        spec:
          type: web-service
          parameters: {port: 8080}
          build: {template: dockerfile, path: web}
        ---
        apiVersion: ssp.io/v1alpha1
        kind: Workload
        metadata: {name: web}
        spec:
          component: web
          container: {env: []}
          endpoints: {http: {type: HTTP, port: 8080, visibility: [project]}}
        """,
        "web: component");
    hub.putFile(
        APP,
        "deploy/bindings/dv/web.yaml",
        """
        apiVersion: ssp.io/v1alpha1
        kind: ReleaseBinding
        metadata: {name: web-dv}
        spec:
          component: web
          environment: dv
          overrides: {parameters: {resources: {cpu: 20m, memory: 64Mi}}}
        """,
        "web: dv");
    hub.putFile(
        "fleet",
        "np/" + APP_FILE,
        """
        apiVersion: ssp.io/v1alpha1
        kind: Application
        metadata: {name: e2e-build}
        spec:
          owner: {team: payments}
          clusterSets: [team-payments]
          repository: {url: "http://gitea-http.gitea.svc.cluster.local:3000/ssp/e2e-build.git"}
        """,
        "e2e: onboard " + APP);
    hub.reconcileNow(client, "fleet");
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    hub.deleteFile(APP, "deploy/bindings/dv/web.yaml", "e2e: remove binding");
    if (client != null) {
      // Flux may apply the binding once more from the commit before the deletion; delete it until
      // Flux has the new commit.
      await()
          .atMost(Duration.ofMinutes(4))
          .pollInterval(Duration.ofSeconds(10))
          .ignoreExceptions()
          .until(() -> {
            client.resources(ReleaseBinding.class).inNamespace(NS).delete();
            return client
                .resources(ReleaseBinding.class)
                .inNamespace(NS)
                .list()
                .getItems()
                .isEmpty();
          });
    }
    hub.deleteFile("fleet", "np/" + APP_FILE, "e2e: remove " + APP);
    if (client != null) {
      hub.reconcileNow(client, "fleet");
      await()
          .atMost(Duration.ofMinutes(5))
          .pollInterval(Duration.ofSeconds(5))
          .ignoreExceptions()
          .until(() -> client.namespaces().withName(NS).get() == null);
      client.close();
    }
    hub.deleteRepo(APP);
  }

  static List<BuildRun> builds() {
    return client.resources(BuildRun.class).inNamespace(NS).list().getItems().stream()
        .sorted(Comparator.comparing(b -> b.getMetadata().getCreationTimestamp()))
        .toList();
  }

  static BuildRun latestFinished(int count) {
    List<BuildRun> b = builds();
    assertThat(b).hasSizeGreaterThanOrEqualTo(count);
    BuildRun last = b.getLast();
    assertThat(last.getStatus()).isNotNull();
    assertThat(last.getStatus().phase).as("%s", last.getStatus().message).isIn("Succeeded");
    return last;
  }

  static ReleaseBinding dv() {
    return client.resources(ReleaseBinding.class).inNamespace(NS).withName("web-dv").get();
  }

  static long seconds(BuildRun b) {
    return Duration.between(
            Instant.parse(b.getStatus().startedAt), Instant.parse(b.getStatus().finishedAt))
        .toSeconds();
  }

  @Test
  @Order(1)
  void aPushIsBuiltOnTheBuildClusterAndRunsInDv() {
    await("first build and dv release")
        .atMost(Duration.ofMinutes(10))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          BuildRun b = latestFinished(1);
          ReleaseBinding dv = dv();
          assertThat(dv).isNotNull();
          assertThat(dv.getStatus()).isNotNull();
          assertThat(Conditions.isTrue(dv.getStatus().conditions, Conditions.READY)).isTrue();
          ComponentRelease r =
              client
                  .resources(ComponentRelease.class)
                  .inNamespace(NS)
                  .withName(dv.getStatus().release)
                  .get();
          assertThat(r.getSpec().workload.container.image).isEqualTo(b.getStatus().image);
          assertThat(r.getSpec().sourceCommit).isEqualTo(b.getSpec().revision);
        });
    BuildRun b = builds().getLast();
    assertThat(b.getStatus().cluster).isEqualTo("np-build");
    assertThat(b.getStatus().image).matches("localhost:5000/e2e-build/web@sha256:[0-9a-f]{64}");
    coldSeconds = seconds(b);
  }

  @Test
  @Order(2)
  void aChangedSourceBuildsANewReleaseFasterWithTheCache() {
    String before = dv().getStatus().release;
    hub.putFile(APP, PAGE, "<p>version 2</p>\n", "web: page v2");
    await("second build rolled out to dv")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          BuildRun b = latestFinished(2);
          ReleaseBinding dv = dv();
          assertThat(dv.getStatus().release).isNotEqualTo(before);
          assertThat(Conditions.isTrue(dv.getStatus().conditions, Conditions.READY)).isTrue();
          assertThat(
                  client
                      .resources(Workload.class)
                      .inNamespace(NS)
                      .withName("web")
                      .get()
                      .getSpec()
                      .container
                      .image)
              .isEqualTo(b.getStatus().image);
        });
    long cached = seconds(builds().getLast());
    System.out.printf("BuildIT: first build %d s, second (cached) %d s%n", coldSeconds, cached);
    assertThat(cached).isLessThan(coldSeconds);
  }

  @Test
  @Order(3)
  void aPushThatDoesNotChangeTheSourceMakesNoNewRelease() {
    int releases =
        client.resources(ComponentRelease.class).inNamespace(NS).list().getItems().size();
    String image = builds().getLast().getStatus().image;
    hub.putFile(APP, "README.md", "e2e-build\n", "docs only");
    await("third build")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          BuildRun b = latestFinished(3);
          assertThat(b.getStatus().image).isEqualTo(image);
        });
    assertThat(client.resources(ComponentRelease.class).inNamespace(NS).list().getItems())
        .hasSize(releases);
  }
}
