package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 19 exit check: a caller receives the resolved URL of its dependency (an environment
 * variable on its Deployment), and is refused when the target does not allow it (another
 * application's endpoint without allowedCallers).
 */
@Tag("pr")
class DependencyIT {

  static final String APP = "e2e-deps";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";

  static LocalHub hub;
  static KubernetesClient client;

  static String component(String name, String extra) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: Component
    metadata: {name: %s}
    spec: {type: web-service, parameters: {port: 8080}}
    ---
    apiVersion: ssp.io/v1alpha1
    kind: Workload
    metadata: {name: %s}
    spec:
      component: %s
      container: {image: "nginxinc/nginx-unprivileged:1.29-alpine"}
      endpoints: {api: {type: HTTP, port: 8080, visibility: [project]}}
    %s
    """
        .formatted(name, name, name, extra);
  }

  static String binding(String name) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: ReleaseBinding
    metadata: {name: %s-dv}
    spec: {component: %s, environment: dv}
    """
        .formatted(name, name);
  }

  @BeforeAll
  static void deploy() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(APP, "deploy/components/orders.yaml", component("orders", ""), "orders");
    hub.putFile(
        APP,
        "deploy/components/shop.yaml",
        component(
            "shop",
            """
              dependencies:
                - {component: orders, endpoint: api}
                - {application: checkout, component: checkout-api, endpoint: http, envName: CHECKOUT_URL}
            """),
        "shop calls orders and checkout");
    hub.putFile(APP, "deploy/bindings/dv/orders.yaml", binding("orders"), "orders in dv");
    hub.putFile(APP, "deploy/bindings/dv/shop.yaml", binding("shop"), "shop in dv");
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
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    hub.deleteFile(APP, "deploy/bindings/dv/orders.yaml", "e2e: remove");
    hub.deleteFile(APP, "deploy/bindings/dv/shop.yaml", "e2e: remove");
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

  static List<io.ssp.modules.networking.Sections.Connection> connections() {
    var st =
        io.ssp.sdk.Extensions.get(
            client
                .resources(ReleaseBinding.class)
                .inNamespace(NS)
                .withName("shop-dv")
                .get()
                .getStatus()
                .extensions,
            "networking",
            io.ssp.modules.networking.Sections.Status.class);
    return st == null ? List.of() : st.connections;
  }

  @Test
  void theCallerGetsItsDependencysAddressAndIsRefusedWhereNotAllowed() {
    await("connections reported")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .untilAsserted(() -> {
          var cs = connections();
          assertThat(cs)
              .extracting(c -> c.component + "=" + c.state)
              .containsExactlyInAnyOrder("orders=Resolved", "checkout-api=Refused");
        });
    var orders =
        connections().stream().filter(c -> c.component.equals("orders")).findFirst().orElseThrow();
    assertThat(orders.url).isEqualTo("http://orders." + APP + ".svc.cluster.local:8080/");
    var checkout =
        connections().stream()
            .filter(c -> c.component.equals("checkout-api"))
            .findFirst()
            .orElseThrow();
    assertThat(checkout.message).contains("does not allow callers from application " + APP);

    try (KubernetesClient dv = hub.cluster("payments-dv")) {
      await("variable on the Deployment")
          .atMost(Duration.ofMinutes(4))
          .pollInterval(Duration.ofSeconds(5))
          .ignoreExceptions()
          .untilAsserted(() -> {
            List<EnvVar> env =
                dv.apps()
                    .deployments()
                    .inNamespace(APP)
                    .withName("shop")
                    .get()
                    .getSpec()
                    .getTemplate()
                    .getSpec()
                    .getContainers()
                    .getFirst()
                    .getEnv();
            assertThat(env)
                .anySatisfy(e -> {
                  assertThat(e.getName()).isEqualTo("ORDERS_API_URL");
                  assertThat(e.getValue()).isEqualTo(orders.url);
                });
            assertThat(env).noneMatch(e -> e.getName().equals("CHECKOUT_URL"));
          });
    }
  }
}
