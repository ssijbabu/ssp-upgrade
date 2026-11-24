package io.ssp.core.release;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.NonDeletingOperation;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.Apply;
import io.ssp.sdk.OcmObjects;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@EnableKubernetesMockClient(crud = true)
class ReleaseBindingReconcilerTest {

  KubernetesClient client;

  @SuppressWarnings("unchecked")
  private final Context<ReleaseBinding> bindingContext = mock(Context.class);

  @SuppressWarnings("unchecked")
  private final Context<Component> componentContext = mock(Context.class);

  private final AtomicInteger replicaSetWrites = new AtomicInteger();
  private ReleaseBindingReconciler reconciler;

  @BeforeEach
  void setUp() {
    Apply createOrUpdate =
        new Apply() {
          @Override
          public <T extends HasMetadata> T apply(KubernetesClient c, T object) {
            if ("ManifestWorkReplicaSet".equals(object.getKind())) {
              replicaSetWrites.incrementAndGet();
            }
            T existing = Apply.resource(c, object).get();
            if (existing instanceof GenericKubernetesResource old
                && object instanceof GenericKubernetesResource updated
                && old.getAdditionalProperties().containsKey("status")) {
              updated.setAdditionalProperty("status", old.getAdditionalProperties().get("status"));
            }
            return Apply.resource(c, object).createOr(NonDeletingOperation::update);
          }
        };
    reconciler =
        new ReleaseBindingReconciler(
            client, createOrUpdate, pipeline(), new io.ssp.core.hooks.Gates(client));
    ReleaseTestData.platform(client);
    Component c = client.resource(ReleaseTestData.component()).create();
    client.resource(ReleaseTestData.workload("nginx:1")).create();
    new ComponentReconciler(client, pipeline()).reconcile(c, componentContext);
    client.resource(c).updateStatus();
  }

  /** No module is enabled in these tests: core alone (the render-hook pipeline has no hooks). */
  private io.ssp.core.hooks.Pipeline pipeline() {
    return new io.ssp.core.hooks.Pipeline(
        new io.ssp.core.hooks.HookRegistry(client), new io.ssp.core.hooks.HookClient());
  }

  private ReleaseBinding binding(String yaml) {
    return client
        .resource(Serialization.unmarshal(yaml, ReleaseBinding.class))
        .createOr(NonDeletingOperation::update);
  }

  private GenericKubernetesResource replicaSet() {
    return client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_REPLICA_SET_CONTEXT)
        .inNamespace("app-checkout")
        .withName("checkout-api-dv")
        .get();
  }

  private static final String DV =
      """
      apiVersion: ssp.io/v1alpha1
      kind: ReleaseBinding
      metadata: {name: checkout-api-dv, namespace: app-checkout, uid: b-1, generation: 1}
      spec:
        component: checkout-api
        environment: dv
        overrides: {parameters: {replicas: 2}}
        rollout: {type: Progressive, progressive: {maxConcurrency: 1}}
      """;

  @Test
  void followsTheLatestReleaseAndDeliversItAsTheApplicationsExecutor() {
    ReleaseBinding b = binding(DV);
    reconciler.reconcile(b, bindingContext);

    assertThat(b.getStatus().release).startsWith("checkout-api-");
    var placement =
        client
            .genericKubernetesResources(OcmObjects.PLACEMENT_CONTEXT)
            .inNamespace("app-checkout")
            .withName("checkout-api-dv")
            .get();
    String p = Serialization.asJson(placement.getAdditionalProperties().get("spec"));
    assertThat(p)
        .contains(
            "\"clusterSets\":[\"team-payments\"]",
            "\"ssp.io/environment\":\"dv\"",
            "\"ssp.io/stack\":\"np\"");
    assertThat(placement.getMetadata().getOwnerReferences().getFirst().getName())
        .isEqualTo("checkout-api-dv");

    var rs = replicaSet();
    String spec = Serialization.asJson(rs.getAdditionalProperties().get("spec"));
    assertThat(spec)
        .contains(
            "\"name\":\"ssp-app-checkout\"",
            "\"namespace\":\"checkout\"",
            "\"type\":\"Progressive\"",
            "\"maxConcurrency\":1",
            "\"kind\":\"HorizontalPodAutoscaler\"",
            "WellKnownStatus",
            "desiredReplicas");
    assertThat(
            Conditions.find(b.getStatus().conditions, Conditions.RENDERED)
                .orElseThrow()
                .getStatus())
        .isEqualTo("True");
    assertThat(
            Conditions.find(b.getStatus().conditions, Conditions.DELIVERED)
                .orElseThrow()
                .getReason())
        .isEqualTo("NoClusters");
  }

  @Test
  void anUnchangedRenderDoesNotUpdateTheReplicaSet() {
    ReleaseBinding b = binding(DV);
    for (int i = 0; i < 10; i++) {
      reconciler.reconcile(b, bindingContext);
    }
    assertThat(replicaSetWrites.get()).isEqualTo(1);
    // (replicas would not change the render: the autoscaler removes them.)
    b.getSpec().overrides.parameters =
        Serialization.unmarshal(
            "{\"resources\":{\"cpu\":\"250m\"}}", com.fasterxml.jackson.databind.JsonNode.class);
    reconciler.reconcile(b, bindingContext);
    assertThat(replicaSetWrites.get()).isEqualTo(2);
  }

  @Test
  void readyNeedsTheReplicaSetSummaryAndTheDeploymentsReplicas() {
    ReleaseBinding b = binding(DV);
    reconciler.reconcile(b, bindingContext);
    GenericKubernetesResource rs = replicaSet();
    rs.setAdditionalProperty(
        "status", Map.of("summary", Map.of("total", 1, "applied", 1, "available", 1)));
    client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_REPLICA_SET_CONTEXT)
        .inNamespace("app-checkout")
        .resource(rs)
        .update();

    work(1);
    reconciler.reconcile(b, bindingContext);
    assertThat(
            Conditions.find(b.getStatus().conditions, Conditions.READY).orElseThrow().getStatus())
        .isEqualTo("False");
    assertThat(b.getStatus().clusters.getFirst().state).isEqualTo("Progressing");
    assertThat(
            Conditions.find(b.getStatus().conditions, Conditions.READY).orElseThrow().getMessage())
        .isEqualTo(
            "payments-dv Progressing: Deployment web: rolling out, 2/2 updated, 1/2 replicas available");

    work(2);
    reconciler.reconcile(b, bindingContext);
    assertThat(
            Conditions.find(b.getStatus().conditions, Conditions.READY).orElseThrow().getMessage())
        .endsWith("runs on 1 cluster(s)");
  }

  /**
   * payments-dv (reachable) and its work agent: objects applied, the Deployment {@code
   * available}/2.
   */
  private void work(int available) {
    GenericKubernetesResource mc = new GenericKubernetesResource();
    mc.setApiVersion("cluster.open-cluster-management.io/v1");
    mc.setKind("ManagedCluster");
    mc.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder().withName("payments-dv").build());
    mc.setAdditionalProperty(
        "status",
        Map.of(
            "conditions",
            List.of(Map.of("type", "ManagedClusterConditionAvailable", "status", "True"))));
    client
        .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT)
        .resource(mc)
        .createOr(NonDeletingOperation::update);
    GenericKubernetesResource w = new GenericKubernetesResource();
    w.setApiVersion("work.open-cluster-management.io/v1");
    w.setKind("ManifestWork");
    w.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder()
            .withName("checkout-api-dv-x")
            .withNamespace("payments-dv")
            .withLabels(
                Map.of(
                    "work.open-cluster-management.io/manifestworkreplicaset",
                    "app-checkout.checkout-api-dv"))
            .build());
    w.setAdditionalProperty("status", ClusterHealthTest.workStatus(2, available, 2, "True", null));
    client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
        .inNamespace("payments-dv")
        .resource(w)
        .createOr(NonDeletingOperation::update);
  }

  @Test
  void undeployRemovesTheDelivery() {
    ReleaseBinding b = binding(DV);
    reconciler.reconcile(b, bindingContext);
    b.getSpec().state = "Undeploy";
    reconciler.reconcile(b, bindingContext);
    assertThat(replicaSet()).isNull();
    assertThat(
            Conditions.find(b.getStatus().conditions, Conditions.READY).orElseThrow().getReason())
        .isEqualTo("Undeployed");
  }

  @Test
  void reportsWhatIsMissing() {
    ReleaseBinding b =
        binding(DV.replace("component: checkout-api", "release: checkout-api-0000000000"));
    reconciler.reconcile(b, bindingContext);
    assertThat(
            Conditions.find(b.getStatus().conditions, Conditions.READY).orElseThrow().getMessage())
        .isEqualTo("ComponentRelease checkout-api-0000000000 not found");

    ReleaseBinding qa =
        binding(
            DV.replace("environment: dv", "environment: qa")
                .replace("checkout-api-dv,", "checkout-api-qa,"));
    reconciler.reconcile(qa, bindingContext);
    assertThat(
            Conditions.find(qa.getStatus().conditions, Conditions.READY).orElseThrow().getMessage())
        .isEqualTo("Environment qa not found");
  }

  @Test
  void componentReleasesOnlyWhatRendersAndKeepsOldReleases() {
    var releases =
        client.resources(io.ssp.api.v1alpha1.ComponentRelease.class).inNamespace("app-checkout");
    assertThat(releases.list().getItems()).hasSize(1);
    Component c =
        client
            .resources(Component.class)
            .inNamespace("app-checkout")
            .withName("checkout-api")
            .get();
    client.resource(ReleaseTestData.workload("nginx:2")).update();
    new ComponentReconciler(client, pipeline()).reconcile(c, componentContext);
    assertThat(releases.list().getItems()).hasSize(2);

    var noEndpoints = ReleaseTestData.workload("nginx:3");
    noEndpoints.getSpec().endpoints = Map.of();
    client.resource(noEndpoints).update();
    new ComponentReconciler(client, pipeline()).reconcile(c, componentContext);
    assertThat(releases.list().getItems()).hasSize(2);
    assertThat(
            Conditions.find(c.getStatus().conditions, Conditions.RELEASED)
                .orElseThrow()
                .getMessage())
        .isEqualTo(
            "component type web-service: A web-service needs at least one endpoint. Use another type for workers.");
    assertThat(List.of(c.getStatus().latestRelease)).isNotEmpty();
  }
}
