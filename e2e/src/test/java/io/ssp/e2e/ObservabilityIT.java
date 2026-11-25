package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.ServiceAccountBuilder;
import io.fabric8.kubernetes.api.model.authentication.TokenRequestBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBindingBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Plan week 22 exit check: a component's logs from every cluster it runs on, through SSP's observer
 * API, for someone allowed to read the application, and not for someone who is not. Uses the
 * checkout application (checkout-api runs in dv).
 */
@Tag("pr")
class ObservabilityIT {

  static final String APP = "checkout";
  static final String NS = "app-" + APP;
  // The observability module's API (it was core's observer before the module layout).
  static final String PATH =
      "/api/v1/namespaces/ssp-module-observability/services/http:ssp-observability:8080/proxy/observability/v1/applications/checkout/components/checkout-api/logs?since=30m&limit=50";

  static LocalHub hub;
  static KubernetesClient client;

  @BeforeAll
  static void accounts() {
    hub = new LocalHub();
    client = hub.client();
    for (String sa : new String[] {"e2e-team-member", "e2e-stranger"}) {
      client
          .resource(
              new ServiceAccountBuilder()
                  .withNewMetadata()
                  .withName(sa)
                  .withNamespace(NS)
                  .endMetadata()
                  .build())
          .serverSideApply();
    }
    client
        .resource(
            new RoleBindingBuilder()
                .withNewMetadata()
                .withName("e2e-team-member")
                .withNamespace(NS)
                .endMetadata()
                .withNewRoleRef("rbac.authorization.k8s.io", "ClusterRole", "ssp-application-team")
                .addNewSubject()
                .withKind("ServiceAccount")
                .withName("e2e-team-member")
                .withNamespace(NS)
                .endSubject()
                .build())
        .serverSideApply();
  }

  @AfterAll
  static void cleanUp() {
    if (client != null) {
      client.rbac().roleBindings().inNamespace(NS).withName("e2e-team-member").delete();
      client.serviceAccounts().inNamespace(NS).withName("e2e-team-member").delete();
      client.serviceAccounts().inNamespace(NS).withName("e2e-stranger").delete();
      client.close();
    }
  }

  static String token(String sa) {
    return client
        .serviceAccounts()
        .inNamespace(NS)
        .withName(sa)
        .tokenRequest(
            new TokenRequestBuilder().withNewSpec().withExpirationSeconds(600L).endSpec().build())
        .getStatus()
        .getToken();
  }

  static HttpResponse<String> call(String token) throws Exception {
    var req =
        client
            .getHttpClient()
            .newHttpRequestBuilder()
            .uri(client.getConfiguration().getMasterUrl().replaceAll("/$", "") + PATH)
            .header("X-SSP-Token", token)
            .build();
    return client.getHttpClient().sendAsync(req, String.class).get(60, TimeUnit.SECONDS);
  }

  @Test
  void theTeamSeesItsComponentsLogsFromItsClustersAndOthersDoNot() throws Exception {
    // Traffic, so that nginx writes access logs.
    try (KubernetesClient dv = hub.cluster("payments-dv")) {
      dv.resource(
              new PodBuilder()
                  .withNewMetadata()
                  .withName("e2e-traffic")
                  .withNamespace(APP)
                  .withLabels(Map.of("ssp.io/application", APP, "ssp.io/component", "probe"))
                  .endMetadata()
                  .withNewSpec()
                  .withRestartPolicy("Never")
                  .addNewContainer()
                  .withName("t")
                  .withImage("busybox:1.37")
                  .withCommand(
                      "sh",
                      "-c",
                      "for i in $(seq 30); do wget -q -O /dev/null http://checkout-api.checkout.svc.cluster.local:8080/e2e-observe; sleep 2; done")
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
                  .build())
          .create();
      try {
        String member = token("e2e-team-member");
        await("logs through the observer")
            .atMost(Duration.ofMinutes(5))
            .pollInterval(Duration.ofSeconds(10))
            .ignoreExceptions()
            .untilAsserted(() -> {
              HttpResponse<String> r = call(member);
              assertThat(r.code()).isEqualTo(200);
              JsonNode lines = new ObjectMapper().readTree(r.body());
              assertThat(lines.size()).isPositive();
              assertThat(lines.get(0).path("cluster").asText()).isEqualTo("payments-dv");
              assertThat(r.body()).contains("e2e-observe");
            });
        assertThat(call(token("e2e-stranger")).code()).isEqualTo(403);
        assertThat(call("not-a-token").code()).isEqualTo(401);
      } finally {
        dv.pods().inNamespace(APP).withName("e2e-traffic").delete();
      }
    }
  }
}
