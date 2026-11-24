package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan week 12 exit check, on both local hubs (needs {@code SSP_STACK=pr hack/kind-up.sh}): a
 * release healthy in te is exported with {@code kubectl ssp release export}, an Operator approves
 * the pull request, Gitea signs the merge, pr-hub's Flux applies it, SSP rebuilds the commit on
 * pr-build and the rebuilt image runs in pr. Also: a person cannot write production's application
 * objects, and a commit pushed around the pull request (unsigned) is not applied.
 */
@Tag("stack-pr")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProductionIT {

  static final String APP = "checkout";
  static final String NS = "app-" + APP;
  static final String COMPONENT = "checkout-api";
  static final Path ROOT = Path.of(System.getProperty("ssp.e2e.root", ".."));

  static LocalHub hub;
  static KubernetesClient np;
  static KubernetesClient pr;
  static String release;

  @BeforeAll
  static void bothHubs() {
    Assumptions.assumeTrue(
        LocalHub.hasContext("kind-pr-hub"), "no production hub (SSP_STACK=pr hack/kind-up.sh)");
    hub = new LocalHub();
    np = hub.client();
    pr = hub.prHub();
  }

  @AfterAll
  static void close() {
    if (np != null) {
      np.close();
    }
    if (pr != null) {
      pr.close();
    }
  }

  @Test
  @Order(1)
  void aReleaseHealthyInTeIsExportedApprovedRebuiltAndRunsInPr() throws Exception {
    // The release that runs in dv, promoted to te.
    release = binding(np, "dv").getStatus().release;
    hub.putFile(
        APP,
        "deploy/bindings/te/" + COMPONENT + ".yaml",
        """
        apiVersion: ssp.io/v1alpha1
        kind: ReleaseBinding
        metadata:
          name: %s-te
        spec:
          component: %s
          environment: te
          release: %s
        """
            .formatted(COMPONENT, COMPONENT, release),
        "e2e: promote " + release + " to te");
    await("ready in te")
        .atMost(Duration.ofMinutes(6))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> {
          ReleaseBinding te = binding(np, "te");
          return release.equals(te.getStatus().release)
              && Conditions.isTrue(te.getStatus().conditions, Conditions.READY);
        });

    // Export, as the developer.
    Path checkout = Files.createTempDirectory("releases-pr");
    String remote =
        hub.setting("GITEA_URL")
                .replace(
                    "://",
                    "://"
                        + hub.setting("GITEA_DEVELOPER")
                        + ":"
                        + hub.setting("GITEA_DEVELOPER_TOKEN")
                        + "@")
            + "/ssp/releases-pr.git";
    run(List.of("git", "clone", "-q", remote, checkout.toString()), Map.of());
    run(List.of("git", "-C", checkout.toString(), "config", "user.name", "developer"), Map.of());
    run(
        List.of("git", "-C", checkout.toString(), "config", "user.email", "developer@ssp.local"),
        Map.of());
    String out =
        cli(
            List.of("release", "export", release, "--app", APP, "--repo", checkout.toString()),
            Map.of("GITEA_TOKEN", hub.setting("GITEA_DEVELOPER_TOKEN")));
    assertThat(out).contains("Opened");

    // An Operator approves; Gitea signs the merge.
    String[] pull =
        hub.openPullRequests("releases-pr").stream()
            .filter(p -> p[1].equals("export/" + release + "-pr"))
            .findFirst()
            .orElseThrow();
    hub.approveAndMerge("releases-pr", pull[0]);
    hub.reconcileNow(pr, "releases-pr");

    // Production applies it, rebuilds the commit, runs the rebuilt image.
    await("rebuilt and running in pr")
        .atMost(Duration.ofMinutes(15))
        .pollInterval(Duration.ofSeconds(10))
        .ignoreExceptions()
        .untilAsserted(() -> {
          ComponentRelease r =
              pr.resources(ComponentRelease.class).inNamespace(NS).withName(release).get();
          assertThat(r.getMetadata().getAnnotations()).containsEntry("ssp.io/exported-from", "np");
          ReleaseBinding b = binding(pr, "pr");
          assertThat(rebuild(b).path("phase").asText()).isEqualTo("Succeeded");
          assertThat(rebuild(b).path("image").asText()).contains("@sha256:");
          assertThat(Conditions.isTrue(b.getStatus().conditions, Conditions.READY)).isTrue();
          assertThat(b.getStatus().release).isEqualTo(release);
        });
    ReleaseBinding b = binding(pr, "pr");
    System.out.printf(
        "ProductionIT: %s rebuilt as %s (same digest as non-production: %s)%n",
        release, rebuild(b).path("image").asText(), rebuild(b).path("reproducible").asText());
  }

  @Test
  @Order(2)
  void aPersonCannotWriteProductionApplicationObjects() {
    ReleaseBinding b = new ReleaseBinding();
    b.setMetadata(new ObjectMetaBuilder().withName("by-hand").withNamespace(NS).build());
    b.setSpec(new ReleaseBindingSpec());
    b.getSpec().component = COMPONENT;
    b.getSpec().environment = "pr";
    // Even the hub's admin (kind's kubernetes-admin): production changes only through releases-pr.
    assertThatThrownBy(() -> pr.resource(b).create())
        .isInstanceOf(KubernetesClientException.class)
        .hasMessageContaining("only Flux may write");
  }

  @Test
  @Order(3)
  void aCommitPushedAroundThePullRequestIsNotApplied() throws Exception {
    // ssp-admin may push to main (break-glass); its commit is not signed by Gitea's key.
    Path checkout = Files.createTempDirectory("releases-pr-push");
    String remote =
        hub.setting("GITEA_URL")
                .replace(
                    "://",
                    "://"
                        + hub.setting("GITEA_ADMIN")
                        + ":"
                        + hub.setting("GITEA_ADMIN_TOKEN")
                        + "@")
            + "/ssp/releases-pr.git";
    run(List.of("git", "clone", "-q", remote, checkout.toString()), Map.of());
    Files.createDirectories(checkout.resolve("apps/" + APP + "/bindings"));
    Files.writeString(
        checkout.resolve("apps/" + APP + "/bindings/unsigned.yaml"),
        """
        apiVersion: ssp.io/v1alpha1
        kind: ReleaseBinding
        metadata:
          name: unsigned
          namespace: %s
        spec:
          component: %s
          environment: pr
        """
            .formatted(NS, COMPONENT),
        StandardCharsets.UTF_8);
    run(List.of("git", "-C", checkout.toString(), "add", "-A"), Map.of());
    run(
        List.of(
            "git",
            "-C",
            checkout.toString(),
            "-c",
            "user.name=ssp-admin",
            "-c",
            "user.email=ssp-admin@ssp.local",
            "commit",
            "-q",
            "-m",
            "e2e: unsigned push"),
        Map.of());
    run(List.of("git", "-C", checkout.toString(), "push", "-q", "origin", "main"), Map.of());
    try {
      hub.reconcileNow(pr, "releases-pr");
      await("Flux refuses the unsigned commit")
          .atMost(Duration.ofMinutes(3))
          .pollInterval(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            GenericKubernetesResource repo =
                pr.genericKubernetesResources("source.toolkit.fluxcd.io/v1", "GitRepository")
                    .inNamespace("flux-system")
                    .withName("releases-pr")
                    .get();
            assertThat(String.valueOf(repo.getAdditionalProperties().get("status")))
                .containsIgnoringCase("verif");
          });
      assertThat(pr.resources(ReleaseBinding.class).inNamespace(NS).withName("unsigned").get())
          .isNull();
    } finally {
      // Back to a signed head: Gitea signs the deletion.
      hub.deleteFile(
          "releases-pr",
          "apps/" + APP + "/bindings/unsigned.yaml",
          "e2e: remove the unsigned binding");
      hub.reconcileNow(pr, "releases-pr");
    }
  }

  static ReleaseBinding binding(KubernetesClient c, String env) {
    return c.resources(ReleaseBinding.class).inNamespace(NS).list().getItems().stream()
        .filter(b -> env.equals(b.getSpec().environment))
        .filter(b -> COMPONENT.equals(b.getSpec().component))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + env + " binding of " + COMPONENT));
  }

  /** Runs kubectl-ssp against the np hub (a kubeconfig of its context only). */
  static String cli(List<String> args, Map<String, String> env) throws Exception {
    // kubectl-ssp is an uber-jar (cli/target/*-runner.jar); build it when it is not there.
    if (runnerJar() == null) {
      run(
          List.of(
              ROOT.resolve("mvnw").toString(),
              "-q",
              "-f",
              ROOT.resolve("pom.xml").toString(),
              "-pl",
              "cli",
              "-am",
              "package",
              "-DskipTests",
              "-Dspotless.check.skip=true"),
          Map.of());
    }
    Path jar = runnerJar();
    Path kubeconfig = Files.createTempFile("np-hub", ".kubeconfig");
    Files.writeString(
        kubeconfig,
        run(
            List.of(
                "kubectl",
                "config",
                "view",
                "--raw",
                "--minify",
                "--flatten",
                "--context",
                LocalHub.CONTEXT),
            Map.of()));
    List<String> cmd = new ArrayList<>(List.of("java", "-jar", jar.toString()));
    cmd.addAll(args);
    Map<String, String> e = new java.util.HashMap<>(env);
    e.put("KUBECONFIG", kubeconfig.toString());
    return run(cmd, e);
  }

  static Path runnerJar() throws IOException {
    Path target = ROOT.resolve("cli/target");
    if (!Files.isDirectory(target)) {
      return null;
    }
    try (var files = Files.list(target)) {
      return files
          .filter(f -> f.getFileName().toString().endsWith("-runner.jar"))
          .findFirst()
          .orElse(null);
    }
  }

  static String run(List<String> cmd, Map<String, String> env)
      throws IOException, InterruptedException {
    ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
    pb.environment().putAll(env);
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (!p.waitFor(10, TimeUnit.MINUTES) || p.exitValue() != 0) {
      throw new IllegalStateException(
          String.join(" ", cmd.subList(0, Math.min(3, cmd.size()))) + " failed: " + out);
    }
    return out;
  }

  /** The supply-chain module's report on a binding (status.extensions.supply-chain.rebuild). */
  static com.fasterxml.jackson.databind.JsonNode rebuild(ReleaseBinding b) {
    var section = b.getStatus().extensions.get("supply-chain");
    return section == null
        ? com.fasterxml.jackson.databind.node.MissingNode.getInstance()
        : section.path("rebuild");
  }
}
