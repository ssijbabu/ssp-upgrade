package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 23 exit check: an alert from a team's trait reaches the SRE channel without anyone
 * handling a credential, and opens an incident on the binding (the environment turns incidents on).
 */
@Tag("pr")
class AlertIT {

  static final String APP = "e2e-alerts";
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
        "deploy/components/web.yaml",
        """
        apiVersion: ssp.io/v1alpha1
        kind: Component
        metadata: {name: web}
        spec:
          type: web-service
          parameters: {port: 8080}
          traits:
            - name: alert-rules
              parameters:
                rules:
                  - {name: E2eAlwaysFiring, expr: "vector(1)", for: 0s, severity: info, summary: "e2e alert"}
        ---
        apiVersion: ssp.io/v1alpha1
        kind: Workload
        metadata: {name: web}
        spec:
          component: web
          container: {image: "nginxinc/nginx-unprivileged:1.29-alpine"}
          endpoints: {http: {type: HTTP, port: 8080}}
        """,
        "web with an alert");
    hub.putFile(
        APP,
        "deploy/bindings/dv/web.yaml",
        "apiVersion: ssp.io/v1alpha1\nkind: ReleaseBinding\nmetadata: {name: web-dv}\nspec: {component: web, environment: dv}\n",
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
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    hub.deleteFile(APP, "deploy/bindings/dv/web.yaml", "e2e: remove");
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
  void theTeamsAlertReachesTheSreChannelAndOpensAnIncident() {
    await("web Ready")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() ->
            Conditions.isTrue(
                client
                    .resources(ReleaseBinding.class)
                    .inNamespace(NS)
                    .withName("web-dv")
                    .get()
                    .getStatus()
                    .conditions,
                Conditions.READY));
    assertThat(
            client
                .configMaps()
                .inNamespace(NS)
                .withName("alert-rules-web-dv")
                .get()
                .getData()
                .get("rules.yaml"))
        .contains("E2eAlwaysFiring", APP);
    await("in the SRE channel")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(15))
        .ignoreExceptions()
        .untilAsserted(() ->
            assertThat(
                    client
                        .apps()
                        .deployments()
                        .inNamespace("ssp-observe")
                        .withName("sre-channel")
                        .getLog())
                .contains("E2eAlwaysFiring")
                .contains(APP));
    await("an incident on the binding")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(client.v1().events().inNamespace(NS).list().getItems())
                .anySatisfy(e -> {
                  assertThat(e.getReason()).isEqualTo("Incident");
                  assertThat(e.getInvolvedObject().getName()).isEqualTo("web-dv");
                  assertThat(e.getMessage()).contains("E2eAlwaysFiring");
                }));
  }
}
