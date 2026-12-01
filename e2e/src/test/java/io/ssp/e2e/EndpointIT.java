package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan week 17 exit check: an endpoint with {@code project} visibility is reachable inside the
 * application only; one with {@code external} visibility is reachable through the external gateway.
 * Also: the binding reports each endpoint's address.
 */
@Tag("pr")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EndpointIT {

  static final String APP = "e2e-endpoints";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";
  static final String CLUSTER = "payments-dv";

  static LocalHub hub;
  static KubernetesClient client;

  @BeforeAll
  static void deploy() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(
        APP,
        "deploy/components/web.yaml",
        """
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
          container: {image: "nginxinc/nginx-unprivileged:1.29-alpine"}
          endpoints:
            site: {type: HTTP, port: 8080, visibility: [project, external]}
        """,
        "web with a project and an external endpoint");
    hub.putFile(
        APP,
        "deploy/bindings/dv/web.yaml",
        """
        apiVersion: ssp.io/v1alpha1
        kind: ReleaseBinding
        metadata: {name: web-dv}
        spec: {component: web, environment: dv}
        """,
        "web in dv");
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
    await("web Ready in dv")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> {
          ReleaseBinding b =
              client.resources(ReleaseBinding.class).inNamespace(NS).withName("web-dv").get();
          return Conditions.isTrue(b.getStatus().conditions, Conditions.READY);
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
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      c.namespaces().withName("e2e-outsider").delete();
    }
    hub.deleteRepo(APP);
    client.close();
  }

  @Test
  @Order(1)
  void theBindingReportsEachEndpointsAddress() {
    ReleaseBinding b =
        client.resources(ReleaseBinding.class).inNamespace(NS).withName("web-dv").get();
    // Addresses are the networking module's report on the binding (status.extensions.networking).
    io.ssp.modules.networking.Sections.Status st =
        io.ssp.sdk.Extensions.get(
            b.getStatus().extensions,
            "networking",
            io.ssp.modules.networking.Sections.Status.class);
    assertThat(st.endpoints)
        .extracting(a -> a.visibility + " " + a.url)
        .containsExactlyInAnyOrder(
            "project http://web." + APP + ".svc.cluster.local:8080/",
            "external https://" + APP + "-web.dv.ssp.local/");
  }

  @Test
  @Order(2)
  void aProjectEndpointIsReachableFromTheApplicationOnly() {
    String url = "http://web." + APP + ".svc.cluster.local:8080/";
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      assertThat(probe(c, APP, url, Map.of())).as("from the application's namespace").isTrue();
      c.resource(
              new NamespaceBuilder()
                  .withNewMetadata()
                  .withName("e2e-outsider")
                  .endMetadata()
                  .build())
          .serverSideApply();
      assertThat(probe(c, "e2e-outsider", url, Map.of())).as("from another namespace").isFalse();
    }
  }

  @Test
  @Order(3)
  void anExternalEndpointIsReachableThroughTheExternalGateway() {
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      // The gateway's Service (kgateway names it after the Gateway), with the route's host name.
      assertThat(
              probe(
                  c,
                  APP,
                  "http://ssp-gateway.ssp-gateway.svc.cluster.local:8080/",
                  Map.of("Host", APP + "-web.dv.ssp.local")))
          .isTrue();
    }
  }

  /** Runs wget once in a pod; true when it got a response. */
  static boolean probe(
      KubernetesClient c, String namespace, String url, Map<String, String> headers) {
    String name = "probe-" + Long.toString(System.nanoTime(), 36);
    StringBuilder args = new StringBuilder("wget -q -T 5 -O /dev/null");
    headers.forEach(
        (k, v) -> args.append(" --header '").append(k).append(": ").append(v).append("'"));
    args.append(" '").append(url).append("'");
    Pod pod =
        new PodBuilder()
            .withNewMetadata()
            .withName(name)
            .withNamespace(namespace)
            .withLabels(Map.of("ssp.io/application", APP, "ssp.io/component", "probe"))
            .endMetadata()
            .withNewSpec()
            .withRestartPolicy("Never")
            .addNewContainer()
            .withName("probe")
            .withImage("busybox:1.37")
            .withCommand("sh", "-c", args.toString())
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
          .atMost(Duration.ofMinutes(2))
          .pollInterval(Duration.ofSeconds(2))
          .until(() -> {
            Pod p = c.pods().inNamespace(namespace).withName(name).get();
            return p.getStatus() != null
                && ("Succeeded".equals(p.getStatus().getPhase())
                    || "Failed".equals(p.getStatus().getPhase()));
          });
      return "Succeeded"
          .equals(c.pods().inNamespace(namespace).withName(name).get().getStatus().getPhase());
    } finally {
      c.pods().inNamespace(namespace).withName(name).delete();
    }
  }
}
