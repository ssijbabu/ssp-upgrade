package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.modules.resources.api.Resource;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 20 exit check: a Resource of type postgres becomes ready, and the binding of a workload
 * that uses it waits for it, then receives its outputs as environment variables.
 */
@Tag("pr")
class ResourceIT {

  static final String APP = "e2e-resources";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";

  static LocalHub hub;
  static KubernetesClient client;

  @BeforeAll
  static void deploy() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(
        APP,
        "deploy/components/api.yaml",
        """
        apiVersion: ssp.io/v1alpha1
        kind: Component
        metadata: {name: api}
        spec: {type: web-service, parameters: {port: 8080}}
        ---
        apiVersion: ssp.io/v1alpha1
        kind: Workload
        metadata: {name: api}
        spec:
          component: api
          container: {image: "nginxinc/nginx-unprivileged:1.29-alpine"}
          endpoints: {http: {type: HTTP, port: 8080}}
          uses: [{resource: orders-db, envPrefix: DB_}]
        """,
        "api uses orders-db");
    hub.putFile(
        APP,
        "deploy/bindings/dv/api.yaml",
        "apiVersion: ssp.io/v1alpha1\nkind: ReleaseBinding\nmetadata: {name: api-dv}\nspec: {component: api, environment: dv}\n",
        "api in dv");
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
    hub.deleteFile(APP, "deploy/bindings/dv/api.yaml", "e2e: remove");
    hub.deleteFile(APP, "deploy/resources/orders-db.yaml", "e2e: remove");
    await()
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(10))
        .ignoreExceptions()
        .until(() -> {
          client.resources(ReleaseBinding.class).inNamespace(NS).delete();
          client.resources(Resource.class).inNamespace(NS).delete();
          return client.resources(ReleaseBinding.class).inNamespace(NS).list().getItems().isEmpty()
              && client.resources(Resource.class).inNamespace(NS).list().getItems().isEmpty();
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

  static ReleaseBinding binding() {
    return client.resources(ReleaseBinding.class).inNamespace(NS).withName("api-dv").get();
  }

  @Test
  void theBindingWaitsForItsResourceThenGetsItsOutputs() {
    await("binding waits for the resource")
        .atMost(Duration.ofMinutes(6))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .untilAsserted(() ->
            assertThat(
                    Conditions.find(binding().getStatus().conditions, Conditions.READY)
                        .orElseThrow()
                        .getReason())
                .isEqualTo("WaitingForResources"));

    hub.putFile(
        APP,
        "deploy/resources/orders-db.yaml",
        """
        apiVersion: resources.ssp.io/v1beta2
        kind: Resource
        metadata: {name: orders-db}
        spec: {type: postgres, environment: dv, parameters: {database: orders}}
        """,
        "orders-db in dv");
    await("postgres ready")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() ->
            Conditions.isTrue(
                client
                    .resources(Resource.class)
                    .inNamespace(NS)
                    .withName("orders-db")
                    .get()
                    .getStatus()
                    .conditions,
                Conditions.READY));
    await("binding ready with the outputs")
        .atMost(Duration.ofMinutes(6))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> Conditions.isTrue(binding().getStatus().conditions, Conditions.READY));
    try (KubernetesClient dv = hub.cluster("payments-dv")) {
      List<EnvVar> env =
          dv.apps()
              .deployments()
              .inNamespace(APP)
              .withName("api")
              .get()
              .getSpec()
              .getTemplate()
              .getSpec()
              .getContainers()
              .getFirst()
              .getEnv();
      assertThat(env)
          .extracting(e -> e.getName() + "=" + e.getValue())
          .contains(
              "DB_HOST=orders-db." + APP + ".svc.cluster.local",
              "DB_PORT=5432",
              "DB_DATABASE=orders");
      assertThat(dv.configMaps().inNamespace(APP).withName("orders-db-outputs").get().getData())
          .containsEntry("database", "orders");
    }
  }
}
