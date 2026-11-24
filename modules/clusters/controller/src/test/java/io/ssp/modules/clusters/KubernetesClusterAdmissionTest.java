package io.ssp.modules.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReview;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.core.Fixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KubernetesClusterAdmissionTest {

  private static final String FLUX = "system:serviceaccount:flux-system:flux-fleet";
  private final KubernetesSerialization json = new KubernetesSerialization();

  private KubernetesClusterAdmission admission(List<String> writers) {
    Map<String, ClusterType> types = Map.of("local-small", Fixtures.localSmall());
    return new KubernetesClusterAdmission(json, types::get, writers, name -> List.of());
  }

  private String review(
      String operation, String user, KubernetesCluster object, KubernetesCluster old) {
    String obj = object == null ? "null" : json.asJson(object);
    String oldObj = old == null ? "null" : json.asJson(old);
    return """
    {"apiVersion": "admission.k8s.io/v1", "kind": "AdmissionReview",
     "request": {"uid": "abc", "operation": "%s", "name": "payments-dv",
       "kind": {"group": "ssp.io", "version": "v1alpha1", "kind": "KubernetesCluster"},
       "resource": {"group": "ssp.io", "version": "v1alpha1", "resource": "kubernetesclusters"},
       "userInfo": {"username": "%s"}, "object": %s, "oldObject": %s}}
    """
        .formatted(operation, user, obj, oldObj);
  }

  private AdmissionReview send(KubernetesClusterAdmission a, String body) {
    return json.unmarshal(a.review(body), AdmissionReview.class);
  }

  @Test
  void allowsAValidCreate() {
    var reply =
        send(
            admission(List.of()),
            review(
                "CREATE",
                "alice",
                Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1"),
                null));
    assertThat(reply.getResponse().getUid()).isEqualTo("abc");
    assertThat(reply.getResponse().getAllowed()).isTrue();
  }

  @Test
  void refusesAnInvalidCreateWithAllProblems() {
    var reply =
        send(
            admission(List.of()),
            review(
                "CREATE",
                "alice",
                Fixtures.cluster("payments-dv", "payments", "dv", "v1.20.0"),
                null));
    assertThat(reply.getResponse().getAllowed()).isFalse();
    assertThat(reply.getResponse().getStatus().getMessage())
        .contains("does not allow version v1.20.0");
  }

  @Test
  void onlyConfiguredWritersMayChangeRequests() {
    var a = admission(List.of(FLUX));
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");

    assertThat(send(a, review("CREATE", FLUX, kc, null)).getResponse().getAllowed()).isTrue();
    var refused = send(a, review("CREATE", "alice", kc, null)).getResponse();
    assertThat(refused.getAllowed()).isFalse();
    assertThat(refused.getStatus().getMessage()).contains("changed through Git");
    assertThat(send(a, review("DELETE", "alice", null, kc)).getResponse().getAllowed()).isFalse();
  }

  @Test
  void metadataOnlyUpdatesAreNotRechecked() {
    var old = Fixtures.cluster("payments-dv", "payments", "dv", "v1.20.0");
    var withFinalizer = Fixtures.cluster("payments-dv", "payments", "dv", "v1.20.0");
    withFinalizer.getMetadata().setFinalizers(List.of("kubernetesclusters.ssp.io/finalizer"));
    assertThat(
            send(admission(List.of()), review("UPDATE", "ssp", withFinalizer, old))
                .getResponse()
                .getAllowed())
        .isTrue();
  }

  @Test
  void updatesCannotMoveTeams() {
    var old = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var moved = Fixtures.cluster("payments-dv", "orders", "dv", "v1.36.1");
    var reply = send(admission(List.of()), review("UPDATE", "alice", moved, old)).getResponse();
    assertThat(reply.getAllowed()).isFalse();
    assertThat(reply.getStatus().getMessage()).contains("team cannot change");
  }

  @Test
  void deleteIsRefusedWhileApplicationsArePlaced() {
    var a =
        new KubernetesClusterAdmission(
            json,
            Map.of("local-small", Fixtures.localSmall())::get,
            List.of(),
            name -> List.of("app-checkout/checkout-api-dv"));
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var reply = send(a, review("DELETE", "flux", null, kc)).getResponse();
    assertThat(reply.getAllowed()).isFalse();
    assertThat(reply.getStatus().getMessage()).contains("app-checkout/checkout-api-dv");
  }
}
