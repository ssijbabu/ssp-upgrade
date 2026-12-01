package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 18 exit check: a canary takes 10 % of the traffic through weighted backends. Two
 * releases that answer differently; the binding runs the first and gives the second 10 %; 200
 * requests through the external gateway are counted.
 */
@Tag("pr")
class CanaryIT {

  static final String APP = "e2e-canary";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";
  static final String CLUSTER = "payments-dv";
  static final int REQUESTS = 200;

  static LocalHub hub;
  static KubernetesClient client;
  static String stable;
  static String canary;

  static String component(String container) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: Component
    metadata: {name: web}
    spec: {type: web-service, parameters: {port: 8080}}
    ---
    apiVersion: ssp.io/v1alpha1
    kind: Workload
    metadata: {name: web}
    spec:
      component: web
      container: %s
      endpoints:
        site: {type: HTTP, port: 8080, visibility: [external]}
    """
        .formatted(container);
  }

  static String latestRelease() {
    Component c = client.resources(Component.class).inNamespace(NS).withName("web").get();
    return c.getStatus().latestRelease;
  }

  @BeforeAll
  static void twoReleases() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(
        APP,
        "deploy/components/web.yaml",
        component("{image: \"nginxinc/nginx-unprivileged:1.29-alpine\"}"),
        "stable: nginx");
    hub.putFile(
        "fleet",
        "np/" + APP_FILE,
        """
        apiVersion: ssp.io/v1alpha1
        kind: Application
        metadata: {name: %s}
        spec:
          owner: {team: payments, groups: [sg-e2e]}
          clusterSets: [team-payments]
          repository: {url: http://gitea-http.gitea.svc.cluster.local:3000/ssp/%s.git}
        """
            .formatted(APP, APP),
        "e2e: onboard " + APP);
    hub.reconcileNow(client, "fleet");
    await("first release")
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> latestRelease() != null);
    stable = latestRelease();
    hub.putFile(
        APP,
        "deploy/components/web.yaml",
        component(
            "{image: \"hashicorp/http-echo:1.0.0\", args: [\"-listen=:8080\", \"-text=canary\"]}"),
        "canary: http-echo");
    await("second release")
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> !stable.equals(latestRelease()));
    canary = latestRelease();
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
          release: %s
          traffic: {canaryRelease: %s, canaryWeight: 10}
        """
            .formatted(stable, canary),
        "web in dv with a 10 % canary");
    await("Ready with the canary")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> {
          ReleaseBinding b =
              client.resources(ReleaseBinding.class).inNamespace(NS).withName("web-dv").get();
          // The progressive-delivery module reports the canary in its status section (it was
          // core's Rendered message before the module layout).
          var pd =
              io.fabric8.kubernetes.client.utils.Serialization.jsonMapper()
                  .valueToTree(b.getStatus())
                  .path("extensions")
                  .path("progressive-delivery");
          return Conditions.isTrue(b.getStatus().conditions, Conditions.READY)
              && canary.equals(pd.path("canaryRelease").asText())
              && pd.path("canaryWeight").asInt() == 10;
        });
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    hub.deleteFile(APP, "deploy/bindings/dv/web.yaml", "e2e: remove binding");
    await()
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(10))
        .ignoreExceptions()
        .until(() -> {
          client.resources(ReleaseBinding.class).inNamespace(NS).delete();
          return client.resources(ReleaseBinding.class).inNamespace(NS).list().getItems().isEmpty();
        });
    hub.deleteFile("fleet", "np/" + APP_FILE, "e2e: remove " + APP);
    hub.reconcileNow(client, "fleet");
    await()
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> client.namespaces().withName(NS).get() == null);
    hub.deleteRepo(APP);
    client.close();
  }

  @Test
  void theCanaryTakesAboutTenPercent() {
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      String script =
          ("i=0; n=0; while [ $i -lt %d ]; do"
                  + " if wget -q -T 5 -O - --header 'Host: %s-web.dv.ssp.local'"
                  + " http://ssp-gateway.ssp-gateway.svc.cluster.local:8080/ | grep -q canary; then n=$((n+1)); fi;"
                  + " i=$((i+1)); done; echo canary=$n")
              .formatted(REQUESTS, APP);
      Pod pod =
          new PodBuilder()
              .withNewMetadata()
              .withName("canary-count")
              .withNamespace(APP)
              .withLabels(Map.of("ssp.io/application", APP, "ssp.io/component", "probe"))
              .endMetadata()
              .withNewSpec()
              .withRestartPolicy("Never")
              .addNewContainer()
              .withName("count")
              .withImage("busybox:1.37")
              .withCommand("sh", "-c", script)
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
      c.resource(pod).create();
      try {
        await()
            .atMost(Duration.ofMinutes(5))
            .pollInterval(Duration.ofSeconds(3))
            .until(() -> {
              Pod p = c.pods().inNamespace(APP).withName("canary-count").get();
              return p.getStatus() != null
                  && ("Succeeded".equals(p.getStatus().getPhase())
                      || "Failed".equals(p.getStatus().getPhase()));
            });
        String log = c.pods().inNamespace(APP).withName("canary-count").getLog();
        Matcher m = Pattern.compile("canary=(\\d+)").matcher(log);
        assertThat(m.find()).as(log).isTrue();
        int n = Integer.parseInt(m.group(1));
        System.out.printf("CanaryIT: %d of %d requests to the canary%n", n, REQUESTS);
        // 10 % of 200 is 20; allow for chance.
        assertThat(n).isBetween(6, 40);
      } finally {
        c.pods().inNamespace(APP).withName("canary-count").delete();
      }
    }
  }
}
