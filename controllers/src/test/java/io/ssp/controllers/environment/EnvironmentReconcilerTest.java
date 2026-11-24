package io.ssp.controllers.environment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.LabelSelector;
import io.fabric8.kubernetes.api.model.LabelSelectorBuilder;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.controllers.registration.OcmObjects;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@EnableKubernetesMockClient(crud = true)
class EnvironmentReconcilerTest {

  KubernetesClient client;

  @SuppressWarnings("unchecked")
  private final Context<Environment> context = mock(Context.class);

  private void cluster(String name, Map<String, String> labels) {
    GenericKubernetesResource mc = new GenericKubernetesResource();
    mc.setApiVersion("cluster.open-cluster-management.io/v1");
    mc.setKind("ManagedCluster");
    mc.setMetadata(new ObjectMetaBuilder().withName(name).withLabels(labels).build());
    client.genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT).resource(mc).create();
  }

  @BeforeEach
  void setUp() {
    cluster(
        "payments-te",
        Map.of("ssp.io/environment", "te", "ssp.io/stack", "np", "ssp.io/team", "payments"));
    cluster(
        "shared-te",
        Map.of("ssp.io/environment", "te", "ssp.io/stack", "np", "ssp.io/team", "shared"));
    cluster("payments-dv", Map.of("ssp.io/environment", "dv", "ssp.io/stack", "np"));
    cluster("payments-te-pr", Map.of("ssp.io/environment", "te", "ssp.io/stack", "pr"));
  }

  private Environment env(String name, LabelSelector selector) {
    Environment e =
        Serialization.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"Environment\",\"metadata\":{\"name\":\""
                + name
                + "\",\"generation\":1},\"spec\":{\"stack\":\"np\"}}",
            Environment.class);
    e.getSpec().clusterSelector = selector;
    return e;
  }

  @Test
  void listsTheRegisteredClustersOfTheEnvironmentAndStack() {
    Environment te = env("te", null);
    new EnvironmentReconciler(client).reconcile(te, context);
    assertThat(te.getStatus().clusters).containsExactly("payments-te", "shared-te");
    assertThat(Conditions.isTrue(te.getStatus().conditions, Conditions.READY)).isTrue();
  }

  @Test
  void appliesTheClusterSelector() {
    Environment te =
        env(
            "te",
            new LabelSelectorBuilder()
                .addNewMatchExpression()
                .withKey("ssp.io/team")
                .withOperator("NotIn")
                .withValues("shared")
                .endMatchExpression()
                .build());
    new EnvironmentReconciler(client).reconcile(te, context);
    assertThat(te.getStatus().clusters).containsExactly("payments-te");
  }

  @Test
  void reportsAnEnvironmentWithoutClusters() {
    Environment qa = env("qa", null);
    new EnvironmentReconciler(client).reconcile(qa, context);
    assertThat(qa.getStatus().clusters).isEmpty();
    assertThat(
            Conditions.find(qa.getStatus().conditions, Conditions.READY).orElseThrow().getReason())
        .isEqualTo("NoClusters");
  }

  @Test
  void selectorSemantics() {
    Map<String, String> l = Map.of("a", "1", "b", "2");
    assertThat(EnvironmentReconciler.matches(null, l)).isTrue();
    assertThat(
            EnvironmentReconciler.matches(
                new LabelSelectorBuilder().withMatchLabels(Map.of("a", "1")).build(), l))
        .isTrue();
    assertThat(
            EnvironmentReconciler.matches(
                new LabelSelectorBuilder().withMatchLabels(Map.of("a", "2")).build(), l))
        .isFalse();
    assertThat(
            EnvironmentReconciler.matches(
                new LabelSelectorBuilder()
                    .addNewMatchExpression()
                    .withKey("b")
                    .withOperator("In")
                    .withValues("2", "3")
                    .endMatchExpression()
                    .build(),
                l))
        .isTrue();
    assertThat(
            EnvironmentReconciler.matches(
                new LabelSelectorBuilder()
                    .addNewMatchExpression()
                    .withKey("c")
                    .withOperator("Exists")
                    .endMatchExpression()
                    .build(),
                l))
        .isFalse();
    assertThat(
            EnvironmentReconciler.matches(
                new LabelSelectorBuilder()
                    .addNewMatchExpression()
                    .withKey("c")
                    .withOperator("DoesNotExist")
                    .endMatchExpression()
                    .build(),
                l))
        .isTrue();
    assertThat(
            EnvironmentReconciler.matches(
                new LabelSelectorBuilder()
                    .addNewMatchExpression()
                    .withKey("a")
                    .withOperator("Bogus")
                    .endMatchExpression()
                    .build(),
                l))
        .isFalse();
  }
}
