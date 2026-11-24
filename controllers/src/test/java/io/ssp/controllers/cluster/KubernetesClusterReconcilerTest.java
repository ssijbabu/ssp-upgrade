package io.ssp.controllers.cluster;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.server.mock.KubernetesMockServer;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.ssp.api.v1alpha1.KubernetesCluster;
import io.ssp.api.v1alpha1.Phase;
import io.ssp.controllers.Fixtures;
import io.ssp.controllers.provider.LocalProvider;
import io.ssp.controllers.provider.ProviderRegistry;
import io.ssp.controllers.registration.OcmObjects;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@EnableKubernetesMockClient(crud = true)
class KubernetesClusterReconcilerTest {

  KubernetesMockServer server;
  KubernetesClient client;

  private KubernetesClusterReconciler reconciler;

  @SuppressWarnings("unchecked")
  private final Context<KubernetesCluster> context = mock(Context.class);

  @BeforeEach
  void setUp() {
    // The mock server has no server-side apply; create or update gives the same end state here.
    Apply createOrUpdate =
        new Apply() {
          @Override
          public <T extends io.fabric8.kubernetes.api.model.HasMetadata> T apply(
              KubernetesClient c, T object) {
            // Like the real API server, writing spec must not reset status.
            T existing = Apply.resource(c, object).get();
            if (existing instanceof GenericKubernetesResource old
                && object instanceof GenericKubernetesResource updated
                && old.getAdditionalProperties().containsKey("status")) {
              updated.setAdditionalProperty("status", old.getAdditionalProperties().get("status"));
            }
            return Apply.resource(c, object)
                .createOr(io.fabric8.kubernetes.client.dsl.NonDeletingOperation::update);
          }
        };
    reconciler =
        new KubernetesClusterReconciler(
            client, new ProviderRegistry(List.of(new LocalProvider())), createOrUpdate);
    client.resource(Fixtures.localSmall()).create();
    client.resource(Fixtures.kindnet()).create();
  }

  private KubernetesCluster request(String name, String team, String env) {
    return client.resource(Fixtures.cluster(name, team, env, "v1.36.1")).create();
  }

  private GenericKubernetesResource capi(String name) {
    return client
        .genericKubernetesResources(KubernetesClusterReconciler.CAPI_CLUSTER_CONTEXT)
        .inNamespace(name)
        .withName(name)
        .get();
  }

  @Test
  void createsNamespaceResourcesAndClusterApiCluster() {
    var kc = request("payments-dv", "payments", "dv");

    var control = reconciler.reconcile(kc, context);

    assertThat(client.namespaces().withName("payments-dv").get().getMetadata().getLabels())
        .containsEntry("ssp.io/cluster", "payments-dv");
    assertThat(client.configMaps().inNamespace("payments-dv").withName("kindnet").get())
        .isNotNull();
    assertThat(capi("payments-dv")).isNotNull();
    assertThat(control.isPatchStatus()).isTrue();
    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Provisioning);
    assertThat(kc.getStatus().getMessage()).isEqualTo("Creating infrastructure");
    assertThat(kc.getStatus().getClusterRef().getNamespace()).isEqualTo("payments-dv");
  }

  private GenericKubernetesResource managedCluster(String name) {
    return client
        .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT)
        .withName(name)
        .get();
  }

  @Test
  void registersTheClusterWithOcm() {
    var kc = request("payments-dv", "payments", "dv");

    reconciler.reconcile(kc, context);

    assertThat(managedCluster("payments-dv").getMetadata().getLabels())
        .containsEntry("cluster.open-cluster-management.io/clusterset", "team-payments");
    assertThat(
            client
                .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_SET_CONTEXT)
                .withName("team-payments")
                .get())
        .isNotNull();
    assertThat(
            client
                .rbac()
                .roles()
                .inNamespace("payments-dv")
                .withName("ssp-ocm-import-kubeconfig")
                .get()
                .getRules()
                .getFirst()
                .getResourceNames())
        .containsExactly("payments-dv-kubeconfig");
  }

  @Test
  void readyWhenAvailableInOcmWithHealthyAddOns() {
    var kc = request("payments-dv", "payments", "dv");
    reconciler.reconcile(kc, context);
    nodesReady("payments-dv");

    GenericKubernetesResource mc = managedCluster("payments-dv");
    mc.setAdditionalProperty(
        "status",
        Map.of(
            "conditions",
            List.of(
                Map.of("type", "ManagedClusterJoined", "status", "True"),
                Map.of("type", "ManagedClusterConditionAvailable", "status", "True"))));
    client.genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT).resource(mc).update();

    reconciler.reconcile(kc, context);

    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Ready);
    assertThat(kc.getStatus().getMessage()).isEqualTo("Ready");
  }

  private void nodesReady(String name) {
    GenericKubernetesResource cluster = capi(name);
    cluster.setAdditionalProperty(
        "status",
        Map.of(
            "phase", "Provisioned",
            // Cluster API has reconciled the current spec.
            "observedGeneration", cluster.getMetadata().getGeneration(),
            "conditions",
                List.of(
                    Map.of("type", "InfrastructureReady", "status", "True"),
                    Map.of("type", "ControlPlaneAvailable", "status", "True"),
                    Map.of("type", "WorkersAvailable", "status", "True"),
                    Map.of("type", "TopologyReconciled", "status", "True"),
                    Map.of("type", "RollingOut", "status", "False"),
                    Map.of("type", "ControlPlaneMachinesUpToDate", "status", "True"),
                    Map.of("type", "WorkerMachinesUpToDate", "status", "True")),
            "controlPlane", Map.of("desiredReplicas", 1, "readyReplicas", 1, "upToDateReplicas", 1),
            "workers", Map.of("desiredReplicas", 1, "readyReplicas", 1, "upToDateReplicas", 1)));
    client
        .genericKubernetesResources(KubernetesClusterReconciler.CAPI_CLUSTER_CONTEXT)
        .inNamespace(name)
        .resource(cluster)
        .update();
  }

  @Test
  void reportsRegisteringOnceClusterApiNodesAreReady() {
    var kc = request("payments-dv", "payments", "dv");
    reconciler.reconcile(kc, context);
    nodesReady("payments-dv");

    reconciler.reconcile(kc, context);

    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Registering);
    assertThat(kc.getStatus().getKubernetesVersion()).isEqualTo("v1.36.1");
  }

  @Test
  void invalidRequestFailsWithoutCreatingAnything() {
    var kc = request("payments-dv", "payments", "pr");

    reconciler.reconcile(kc, context);

    assertThat(kc.getStatus().getPhase()).isEqualTo(Phase.Failed);
    assertThat(kc.getStatus().getMessage()).contains("does not allow environment \"pr\"");
    assertThat(client.namespaces().withName("payments-dv").get()).isNull();
  }

  @Test
  void cleanupLeavesOcmThenDeletesMachinesThenNamespace() {
    var kc = request("payments-dv", "payments", "dv");
    reconciler.reconcile(kc, context);

    assertThat(reconciler.cleanup(kc, context).isRemoveFinalizer()).isFalse();
    assertThat(managedCluster("payments-dv")).isNull();
    assertThat(capi("payments-dv")).as("machines kept until the cluster has left OCM").isNotNull();
    assertThat(kc.getStatus().getMessage()).isEqualTo("Removing the cluster from OCM");

    assertThat(reconciler.cleanup(kc, context).isRemoveFinalizer()).isFalse();
    assertThat(capi("payments-dv")).isNull();
    assertThat(client.namespaces().withName("payments-dv").get()).isNotNull();

    assertThat(reconciler.cleanup(kc, context).isRemoveFinalizer()).isFalse();
    assertThat(client.namespaces().withName("payments-dv").get()).isNull();

    assertThat(reconciler.cleanup(kc, context).isRemoveFinalizer()).isTrue();
  }

  @Test
  void workOfAClusterThatIsGoneIsReleased() {
    var kc = request("payments-dv", "payments", "dv");
    reconciler.reconcile(kc, context);
    var capiClusters =
        client.genericKubernetesResources(KubernetesClusterReconciler.CAPI_CLUSTER_CONTEXT);
    capiClusters.inNamespace("payments-dv").withName("payments-dv").delete();

    GenericKubernetesResource work =
        io.fabric8.kubernetes.client.utils.Serialization.unmarshal(
            """
            apiVersion: work.open-cluster-management.io/v1
            kind: ManifestWork
            metadata:
              name: addon-ssp-baseline-deploy-0
              namespace: payments-dv
              finalizers: [cluster.open-cluster-management.io/manifest-work-cleanup]
            spec: {}
            """,
            GenericKubernetesResource.class);
    var works =
        client
            .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
            .inNamespace("payments-dv");
    works.resource(work).create();

    assertThat(reconciler.cleanup(kc, context).isRemoveFinalizer()).isFalse();

    var left = works.withName("addon-ssp-baseline-deploy-0").get();
    assertThat(left == null || left.getMetadata().getFinalizers().isEmpty())
        .as("cleanup finalizer released")
        .isTrue();
    assertThat(kc.getStatus().getMessage())
        .isEqualTo("Removing what is left of the cluster in OCM");
  }

  @Test
  void cleanupWaitsWhileApplicationsArePlaced() {
    var kc = request("payments-dv", "payments", "dv");
    reconciler.reconcile(kc, context);
    GenericKubernetesResource decision =
        io.fabric8.kubernetes.client.utils.Serialization.unmarshal(
            """
            apiVersion: cluster.open-cluster-management.io/v1beta1
            kind: PlacementDecision
            metadata:
              name: checkout-api-dv-decision-1
              namespace: app-checkout
              labels: {cluster.open-cluster-management.io/placement: checkout-api-dv}
            status:
              decisions: [{clusterName: payments-dv, reason: ""}]
            """,
            GenericKubernetesResource.class);
    client
        .genericKubernetesResources(OcmObjects.PLACEMENT_DECISION_CONTEXT)
        .inNamespace("app-checkout")
        .resource(decision)
        .create();

    assertThat(reconciler.cleanup(kc, context).isRemoveFinalizer()).isFalse();
    assertThat(capi("payments-dv")).isNotNull();
    assertThat(kc.getStatus().getMessage()).contains("app-checkout/checkout-api-dv");
  }

  @Test
  void cleanupLeavesNamespacesItDidNotCreate() {
    var kc = request("payments-dv", "payments", "dv");
    client
        .namespaces()
        .resource(
            new io.fabric8.kubernetes.api.model.NamespaceBuilder()
                .withNewMetadata()
                .withName("payments-dv")
                .endMetadata()
                .build())
        .create();

    assertThat(reconciler.cleanup(kc, context).isRemoveFinalizer()).isTrue();
    assertThat(client.namespaces().withName("payments-dv").get()).isNotNull();
  }
}
