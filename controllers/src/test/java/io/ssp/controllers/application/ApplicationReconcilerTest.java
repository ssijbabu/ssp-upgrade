package io.ssp.controllers.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.NonDeletingOperation;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.ApplicationType;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.controllers.cluster.Apply;
import io.ssp.controllers.registration.OcmObjects;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@EnableKubernetesMockClient(crud = true)
class ApplicationReconcilerTest {

  KubernetesClient client;

  private ApplicationReconciler reconciler;

  @SuppressWarnings("unchecked")
  private final Context<Application> context = mock(Context.class);

  @BeforeEach
  void setUp() throws IOException {
    Apply createOrUpdate =
        new Apply() {
          @Override
          public <T extends HasMetadata> T apply(KubernetesClient c, T object) {
            T existing = Apply.resource(c, object).get();
            if (existing instanceof GenericKubernetesResource old
                && object instanceof GenericKubernetesResource updated
                && old.getAdditionalProperties().containsKey("status")) {
              updated.setAdditionalProperty("status", old.getAdditionalProperties().get("status"));
            }
            return Apply.resource(c, object).createOr(NonDeletingOperation::update);
          }
        };
    reconciler = new ApplicationReconciler(client, createOrUpdate);
    client
        .resource(
            Serialization.unmarshal(
                Files.readString(Path.of("../fixtures/platform/application-types/standard.yaml")),
                ApplicationType.class))
        .create();
    for (String set : List.of("team-payments", "shared-te")) {
      client
          .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_SET_CONTEXT)
          .resource(
              generic(
                  "cluster.open-cluster-management.io/v1beta2",
                  "ManagedClusterSet",
                  set,
                  null,
                  Map.of()))
          .create();
    }
    cluster("payments-dv", "dv");
    cluster("payments-te", "te");
  }

  private void cluster(String name, String env) {
    GenericKubernetesResource mc =
        generic("cluster.open-cluster-management.io/v1", "ManagedCluster", name, null, Map.of());
    mc.getMetadata().setLabels(Map.of("ssp.io/environment", env));
    client.genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT).resource(mc).create();
  }

  private static GenericKubernetesResource generic(
      String apiVersion, String kind, String name, String ns, Map<String, Object> props) {
    GenericKubernetesResource r = new GenericKubernetesResource();
    r.setApiVersion(apiVersion);
    r.setKind(kind);
    r.setMetadata(new ObjectMetaBuilder().withName(name).withNamespace(ns).build());
    props.forEach(r::setAdditionalProperty);
    return r;
  }

  private Application app(String... sets) {
    Application a =
        Serialization.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"Application\",\"metadata\":{\"name\":\"checkout\"},"
                + "\"spec\":{\"owner\":{\"team\":\"payments\",\"groups\":[\"sg-payments-dev\"]},\"type\":\"standard\"}}",
            Application.class);
    a.getSpec().clusterSets = new ArrayList<>(List.of(sets));
    return client.resource(a).createOr(NonDeletingOperation::update);
  }

  /** OCM's placement controller: decide the given clusters. */
  private void decide(String... clusters) {
    List<Map<String, Object>> decisions = new ArrayList<>();
    for (String c : clusters) {
      decisions.add(Map.of("clusterName", c, "reason", ""));
    }
    GenericKubernetesResource d =
        generic(
            "cluster.open-cluster-management.io/v1beta1",
            "PlacementDecision",
            "ssp-namespace-decision-1",
            "app-checkout",
            Map.of("status", Map.of("decisions", decisions)));
    d.getMetadata()
        .setLabels(Map.of("cluster.open-cluster-management.io/placement", "ssp-namespace"));
    client
        .genericKubernetesResources(OcmObjects.PLACEMENT_DECISION_CONTEXT)
        .inNamespace("app-checkout")
        .resource(d)
        .createOr(NonDeletingOperation::update);
  }

  /** A cluster's work agent: report the work applied and available. */
  private void workDone(String cluster) {
    var ref =
        client
            .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
            .inNamespace(cluster)
            .withName("ns-checkout");
    GenericKubernetesResource w = ref.get();
    w.setAdditionalProperty(
        "status",
        Map.of(
            "conditions",
            List.of(
                Map.of("type", "Applied", "status", "True"),
                Map.of("type", "Available", "status", "True"))));
    client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
        .inNamespace(cluster)
        .resource(w)
        .update();
  }

  private GenericKubernetesResource work(String cluster) {
    return client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
        .inNamespace(cluster)
        .withName("ns-checkout")
        .get();
  }

  private String condition(Application a, String type) {
    return Conditions.find(a.getStatus().conditions, type)
        .map(c -> c.getStatus() + " " + c.getReason() + ": " + c.getMessage())
        .orElse("none");
  }

  @Test
  void createsTheHubNamespaceTeamAccessSetBindingsAndPlacement() {
    Application a = app("team-payments", "shared-te");
    reconciler.reconcile(a, context);

    assertThat(client.namespaces().withName("app-checkout").get().getMetadata().getLabels())
        .containsEntry("ssp.io/application", "checkout")
        .containsEntry("ssp.io/team", "payments");
    var rb =
        client
            .rbac()
            .roleBindings()
            .inNamespace("app-checkout")
            .withName("ssp-application-team")
            .get();
    assertThat(rb.getRoleRef().getName()).isEqualTo("ssp-application-team");
    assertThat(rb.getSubjects())
        .extracting(s -> s.getKind() + ":" + s.getName())
        .containsExactly("Group:sg-payments-dev");
    assertThat(
            client
                .genericKubernetesResources(OcmObjects.SET_BINDING_CONTEXT)
                .inNamespace("app-checkout")
                .list()
                .getItems())
        .extracting(b -> b.getMetadata().getName())
        .containsExactlyInAnyOrder("team-payments", "shared-te");
    var placement =
        client
            .genericKubernetesResources(OcmObjects.PLACEMENT_CONTEXT)
            .inNamespace("app-checkout")
            .withName("ssp-namespace")
            .get();
    assertThat(placement.getAdditionalProperties().get("spec").toString())
        .contains("team-payments", "shared-te");
    assertThat(a.getStatus().boundClusterSets).containsExactly("team-payments", "shared-te");
    assertThat(condition(a, Conditions.NAMESPACES_RENDERED))
        .isEqualTo("True Available: no clusters selected");
  }

  @Test
  void rendersTheNamespaceOnEachSelectedClusterAndIsReadyWhenAvailable() {
    Application a = app("team-payments");
    reconciler.reconcile(a, context);
    decide("payments-dv", "payments-te");
    reconciler.reconcile(a, context);

    GenericKubernetesResource w = work("payments-dv");
    assertThat(w.getMetadata().getLabels()).containsEntry("ssp.io/application", "checkout");
    String spec = Serialization.asJson(w.getAdditionalProperties().get("spec"));
    assertThat(spec)
        .contains(
            "\"kind\":\"Namespace\"",
            "\"name\":\"ssp-app-checkout\"",
            "\"kind\":\"ResourceQuota\"",
            "pod-security.kubernetes.io/enforce",
            "\"policy.sigstore.dev/include\":\"true\"");
    @SuppressWarnings("unchecked")
    var workSpec = (java.util.Map<String, Object>) w.getAdditionalProperties().get("spec");
    assertThat(workSpec).as("runs as the work agent").doesNotContainKey("executor");
    assertThat(condition(a, Conditions.NAMESPACES_RENDERED))
        .isEqualTo("False Applying: waiting for payments-dv, payments-te");
    assertThat(condition(a, Conditions.READY)).startsWith("False");

    workDone("payments-dv");
    workDone("payments-te");
    reconciler.reconcile(a, context);
    assertThat(a.getStatus().clusters).containsExactly("payments-dv", "payments-te");
    assertThat(condition(a, Conditions.READY)).isEqualTo("True Onboarded: onboarded");
  }

  @Test
  void followsChangesToTheSetsAndTheSelectedClusters() {
    Application a = app("team-payments", "shared-te");
    reconciler.reconcile(a, context);
    decide("payments-dv", "payments-te");
    reconciler.reconcile(a, context);

    a = app("team-payments");
    decide("payments-dv");
    reconciler.reconcile(a, context);

    assertThat(
            client
                .genericKubernetesResources(OcmObjects.SET_BINDING_CONTEXT)
                .inNamespace("app-checkout")
                .list()
                .getItems())
        .extracting(b -> b.getMetadata().getName())
        .containsExactly("team-payments");
    assertThat(work("payments-te")).isNull();
    assertThat(work("payments-dv")).isNotNull();
  }

  @Test
  void reportsMissingAndInvalidSetsButBindsTheOthers() {
    Application a = app("team-payments", "team-nope", "Bad_Name", "team-payments");
    reconciler.reconcile(a, context);
    assertThat(condition(a, Conditions.CLUSTER_SETS_BOUND))
        .isEqualTo(
            "False InvalidClusterSets: \"Bad_Name\" is not a valid cluster set name; cluster set team-payments is listed twice; cluster set team-nope does not exist");
    assertThat(a.getStatus().boundClusterSets).containsExactly("team-payments");
  }

  @Test
  void refusesANamespaceThatBelongsToSomethingElse() {
    client
        .namespaces()
        .resource(
            new NamespaceBuilder().withNewMetadata().withName("app-checkout").endMetadata().build())
        .create();
    Application a = app("team-payments");
    reconciler.reconcile(a, context);
    assertThat(condition(a, Conditions.NAMESPACE_READY))
        .isEqualTo(
            "False NamespaceTaken: namespace app-checkout exists and does not belong to this application");
    assertThat(
            client
                .genericKubernetesResources(OcmObjects.SET_BINDING_CONTEXT)
                .inNamespace("app-checkout")
                .list()
                .getItems())
        .isEmpty();
  }

  @Test
  void reportsAMissingApplicationType() {
    Application a = app("team-payments");
    a.getSpec().type = "premium";
    reconciler.reconcile(a, context);
    assertThat(condition(a, Conditions.NAMESPACES_RENDERED))
        .isEqualTo("False ApplicationTypeNotFound: ApplicationType premium not found");
  }

  @Test
  void deletionWaitsForReleaseBindingsThenRemovesWorksAndTheNamespace() {
    Application a = app("team-payments");
    reconciler.reconcile(a, context);
    decide("payments-dv");
    reconciler.reconcile(a, context);

    ReleaseBinding rb =
        Serialization.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"ReleaseBinding\",\"metadata\":{\"name\":\"checkout-api-dv\",\"namespace\":\"app-checkout\"},\"spec\":{\"environment\":\"dv\",\"release\":\"r1\"}}",
            ReleaseBinding.class);
    client.resource(rb).create();
    var control = reconciler.cleanup(a, context);
    assertThat(control.isRemoveFinalizer()).isFalse();
    assertThat(condition(a, Conditions.READY))
        .isEqualTo(
            "False Deleting: Waiting: release bindings still exist in app-checkout: checkout-api-dv");
    assertThat(work("payments-dv")).isNotNull();

    client.resource(rb).delete();
    assertThat(reconciler.cleanup(a, context).isRemoveFinalizer()).isFalse();
    assertThat(work("payments-dv")).as("the mock deletes at once").isNull();
    assertThat(reconciler.cleanup(a, context).isRemoveFinalizer()).isFalse();
    assertThat(client.namespaces().withName("app-checkout").get()).isNull();
    assertThat(reconciler.cleanup(a, context).isRemoveFinalizer()).isTrue();
  }

  @Test
  void validSetsReportsEachProblem() {
    Application a = app("a", "a", "-b");
    List<String> problems = new ArrayList<>();
    assertThat(ApplicationReconciler.validSets(a, problems)).containsExactly("a");
    assertThat(problems)
        .containsExactly("cluster set a is listed twice", "\"-b\" is not a valid cluster set name");
  }

  @Test
  void refusesANameTooLongForANamespace() {
    Application a = app("team-payments");
    a.getMetadata().setName("a".repeat(60));
    reconciler.reconcile(a, context);
    assertThat(condition(a, Conditions.NAMESPACE_READY))
        .startsWith("False NameTooLong: the name may have at most 59 characters");
  }
}
