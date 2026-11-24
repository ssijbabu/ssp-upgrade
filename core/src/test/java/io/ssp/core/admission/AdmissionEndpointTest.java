package io.ssp.core.admission;

import io.ssp.modules.clusters.api.KubernetesCluster;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.kubernetes.client.WithKubernetesTestServer;
import io.ssp.core.Fixtures;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Calls the webhook over HTTP in a running Quarkus app, so CDI wiring is tested too. */
@QuarkusTest
@WithKubernetesTestServer(crud = true)
class AdmissionEndpointTest {

  @Inject KubernetesClient client;

  @BeforeEach
  void types() {
    if (client.resources(io.ssp.modules.clusters.api.ClusterType.class).withName("local-small").get()
        == null) {
      client.resource(Fixtures.localSmall()).create();
    }
  }

  private static String review(String version) {
    return """
    {"apiVersion": "admission.k8s.io/v1", "kind": "AdmissionReview",
     "request": {"uid": "u1", "operation": "CREATE", "name": "payments-dv",
       "kind": {"group": "ssp.io", "version": "v1alpha1", "kind": "KubernetesCluster"},
       "resource": {"group": "ssp.io", "version": "v1alpha1", "resource": "kubernetesclusters"},
       "userInfo": {"username": "alice"},
       "object": {"apiVersion": "ssp.io/v1alpha1", "kind": "KubernetesCluster",
         "metadata": {"name": "payments-dv"},
         "spec": {"type": "local-small", "team": "payments", "environment": "dv",
                  "stack": "np", "size": "small", "version": "%s"}}}}
    """
        .formatted(version);
  }

  @Test
  void allowsAValidRequest() {
    given()
        .contentType("application/json")
        .body(review("v1.36.1"))
        .post("/admission/kubernetesclusters")
        .then()
        .statusCode(200)
        .body("response.uid", equalTo("u1"))
        .body("response.allowed", equalTo(true));
  }

  @Test
  void refusesAVersionTheTypeDoesNotAllow() {
    given()
        .contentType("application/json")
        .body(review("v1.20.0"))
        .post("/admission/kubernetesclusters")
        .then()
        .statusCode(200)
        .body("response.allowed", equalTo(false))
        .body("response.status.message", containsString("does not allow version v1.20.0"));
  }
}
