package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.Conditions;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan weeks 5 and 6 on the local hub with the development clusters (hack/dev-clusters.sh): an
 * application onboarded through fleet-np gets its hub namespace, team access, cluster set bindings
 * and its namespace on every cluster of its sets; the hub's admission policy and Flux's scoped
 * writers hold; removing the file removes everything, but not while release bindings exist.
 */
@Tag("pr")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ApplicationOnboardingIT {

  static final String APP = "e2e-shop";
  static final String NS = "app-" + APP;
  static final String FILE = "applications/" + APP + ".yaml";
  static final String GROUP = "sg-e2e-shop";
  static final List<String> CLUSTERS = List.of("payments-dv", "payments-te", "shared-te");

  static final ResourceDefinitionContext SET_BINDINGS =
      ctx(
          "cluster.open-cluster-management.io",
          "v1beta2",
          "ManagedClusterSetBinding",
          "managedclustersetbindings");
  static final ResourceDefinitionContext PLACEMENTS =
      ctx("cluster.open-cluster-management.io", "v1beta1", "Placement", "placements");
  static final ResourceDefinitionContext MWRS =
      ctx(
          "work.open-cluster-management.io",
          "v1alpha1",
          "ManifestWorkReplicaSet",
          "manifestworkreplicasets");
  static final ResourceDefinitionContext WORKS =
      ctx("work.open-cluster-management.io", "v1", "ManifestWork", "manifestworks");
  static final ResourceDefinitionContext KUSTOMIZATIONS =
      ctx("kustomize.toolkit.fluxcd.io", "v1", "Kustomization", "kustomizations");

  private static LocalHub hub;
  private static KubernetesClient client;

  static ResourceDefinitionContext ctx(String g, String v, String k, String p) {
    return new ResourceDefinitionContext.Builder()
        .withGroup(g)
        .withVersion(v)
        .withKind(k)
        .withPlural(p)
        .withNamespaced(true)
        .build();
  }

  @BeforeAll
  static void connect() {
    hub = new LocalHub();
    client = hub.client();
    for (String c : CLUSTERS) {
      assertThat(
              client
                  .genericKubernetesResources(
                      new ResourceDefinitionContext.Builder()
                          .withGroup("cluster.open-cluster-management.io")
                          .withVersion("v1")
                          .withKind("ManagedCluster")
                          .withPlural("managedclusters")
                          .withNamespaced(false)
                          .build())
                  .withName(c)
                  .get())
          .as("cluster %s from hack/dev-clusters.sh", c)
          .isNotNull();
    }
  }

  @AfterAll
  static void cleanUp() {
    if (hub != null) {
      hub.deleteFile("fleet-np", FILE, "e2e: remove " + APP);
      hub.deleteFile("fleet-np", "applications/zz-e2e-escape.yaml", "e2e: remove escape attempt");
    }
    if (client != null) {
      client.resources(io.ssp.api.v1alpha1.ReleaseBinding.class).inNamespace(NS).delete();
      client.close();
    }
  }

  private static Application app() {
    return client.resources(Application.class).withName(APP).get();
  }

  /** A cluster's API, with the kubeconfig Cluster API stores on the hub. */
  static KubernetesClient onCluster(String cluster) {
    String kubeconfig =
        new String(
            Base64.getDecoder()
                .decode(
                    client
                        .secrets()
                        .inNamespace(cluster)
                        .withName(cluster + "-kubeconfig")
                        .get()
                        .getData()
                        .get("value")),
            StandardCharsets.UTF_8);
    return new KubernetesClientBuilder().withConfig(Config.fromKubeconfig(kubeconfig)).build();
  }

  /** The hub API as a person: user and groups (impersonated by the admin). */
  static KubernetesClient as(String user, String... groups) {
    Config c = Config.autoConfigure(LocalHub.CONTEXT);
    c.setImpersonateUsername(user);
    c.setImpersonateGroups(groups);
    return new KubernetesClientBuilder().withConfig(c).build();
  }

  @Test
  @Order(1)
  void onboardingThroughGitCreatesTheNamespaceEverywhere() {
    hub.putFile(
        "fleet-np",
        FILE,
        """
        apiVersion: ssp.io/v1alpha1
        kind: Application
        metadata:
          name: e2e-shop
        spec:
          owner:
            team: payments
            groups: [sg-e2e-shop]
          type: standard
          clusterSets: [team-payments, shared-te]
        """,
        "e2e: onboard " + APP);
    hub.reconcileNow(client, "fleet-np");

    await("application onboarded")
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          Application a = app();
          assertThat(a).isNotNull();
          assertThat(Conditions.isTrue(a.getStatus().conditions, Conditions.READY))
              .as(
                  "%s",
                  a.getStatus() == null ? null : Serialization.asJson(a.getStatus().conditions))
              .isTrue();
        });
    Application a = app();
    assertThat(a.getStatus().namespace).isEqualTo(NS);
    assertThat(a.getStatus().boundClusterSets)
        .containsExactlyInAnyOrder("team-payments", "shared-te");
    assertThat(a.getStatus().clusters).containsExactlyInAnyOrderElementsOf(CLUSTERS);

    assertThat(client.namespaces().withName(NS).get().getMetadata().getLabels())
        .containsEntry("ssp.io/team", "payments");
    assertThat(
            client
                .rbac()
                .roleBindings()
                .inNamespace(NS)
                .withName("ssp-application-team")
                .get()
                .getSubjects())
        .extracting(s -> s.getName())
        .containsExactly(GROUP);
    assertThat(client.genericKubernetesResources(SET_BINDINGS).inNamespace(NS).list().getItems())
        .extracting(b -> b.getMetadata().getName())
        .containsExactlyInAnyOrder("team-payments", "shared-te");

    for (String c : CLUSTERS) {
      try (KubernetesClient k = onCluster(c)) {
        var ns = k.namespaces().withName(APP).get();
        assertThat(ns).as("namespace %s on %s", APP, c).isNotNull();
        assertThat(ns.getMetadata().getLabels())
            .containsEntry("pod-security.kubernetes.io/enforce", "baseline")
            .containsEntry("policy.sigstore.dev/include", "true");
        assertThat(k.serviceAccounts().inNamespace(APP).withName("ssp-app-" + APP).get())
            .isNotNull();
        assertThat(k.rbac().roles().inNamespace(APP).withName("ssp-app-executor").get())
            .isNotNull();
        assertThat(k.resourceQuotas().inNamespace(APP).withName("ssp-quota").get()).isNotNull();
        assertThat(
                k.network().networkPolicies().inNamespace(APP).withName("ssp-default-deny").get())
            .isNotNull();
      }
    }
  }

  @Test
  @Order(2)
  void theTeamMayWriteOnlyItsOwnNamespace() {
    String component =
        "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"Component\",\"metadata\":{\"name\":\"api\"},\"spec\":{\"type\":\"web-service\"}}";
    try (KubernetesClient alice = as("alice@example.com", GROUP)) {
      var c = Serialization.unmarshal(component, GenericKubernetesResource.class);
      c.getMetadata().setNamespace(NS);
      alice.resource(c).dryRun().create();

      c.getMetadata().setNamespace("app-e2e-validation");
      client
          .namespaces()
          .resource(
              new io.fabric8.kubernetes.api.model.NamespaceBuilder()
                  .withNewMetadata()
                  .withName("app-e2e-validation")
                  .endMetadata()
                  .build())
          .serverSideApply();
      assertThatThrownBy(() -> alice.resource(c).dryRun().create())
          .isInstanceOf(KubernetesClientException.class)
          .hasMessageContaining("forbidden");
      var app =
          Serialization.unmarshal(
              "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"Application\",\"metadata\":{\"name\":\"x\"},\"spec\":{\"owner\":{\"team\":\"x\"}}}",
              GenericKubernetesResource.class);
      assertThatThrownBy(() -> alice.resource(app).dryRun().create())
          .isInstanceOf(KubernetesClientException.class)
          .hasMessageContaining("forbidden");
    }
  }

  private static GenericKubernetesResource mwrs(String executorNamespace, String executorName) {
    return Serialization.unmarshal(
        ("""
        {"apiVersion":"work.open-cluster-management.io/v1alpha1","kind":"ManifestWorkReplicaSet",
         "metadata":{"name":"e2e-policy","namespace":"%s"},
         "spec":{"cascadeDeletionPolicy":"Background","placementRefs":[{"name":"ssp-namespace","rolloutStrategy":{"type":"All"}}],
          "manifestWorkTemplate":{"executor":{"subject":{"type":"ServiceAccount","serviceAccount":{"namespace":"%s","name":"%s"}}},
           "workload":{"manifests":[{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"x","namespace":"%s"}}]}}}}
        """)
            .formatted(NS, executorNamespace, executorName, executorNamespace),
        GenericKubernetesResource.class);
  }

  @Test
  @Order(3)
  void onlySspWritesDeliveryObjectsAndOnlyWithTheApplicationsExecutor() {
    // Rule 1: not even a cluster admin may write Placements or ManifestWorkReplicaSets in app-*.
    GenericKubernetesResource placement =
        Serialization.unmarshal(
            "{\"apiVersion\":\"cluster.open-cluster-management.io/v1beta1\",\"kind\":\"Placement\",\"metadata\":{\"name\":\"mine\",\"namespace\":\""
                + NS
                + "\"},\"spec\":{}}",
            GenericKubernetesResource.class);
    assertThatThrownBy(() ->
            client
                .genericKubernetesResources(PLACEMENTS)
                .inNamespace(NS)
                .resource(placement)
                .dryRun()
                .create())
        .hasMessageContaining("only SSP may write Placements in application namespaces");
    assertThatThrownBy(() ->
            client
                .genericKubernetesResources(MWRS)
                .inNamespace(NS)
                .resource(mwrs(APP, "ssp-app-" + APP))
                .dryRun()
                .create())
        .hasMessageContaining(
            "only SSP may write ManifestWorkReplicaSets in application namespaces");

    try (KubernetesClient ssp =
        as(
            "system:serviceaccount:ssp-system:ssp-controllers",
            "system:serviceaccounts",
            "system:serviceaccounts:ssp-system",
            "system:authenticated")) {
      // Rule 2: SSP itself must use ssp-app-<application> in the application's namespace.
      assertThatThrownBy(() ->
              ssp.genericKubernetesResources(MWRS)
                  .inNamespace(NS)
                  .resource(mwrs(APP, "default"))
                  .dryRun()
                  .create())
          .hasMessageContaining("must run as ServiceAccount " + APP + "/ssp-app-" + APP);
      assertThatThrownBy(() ->
              ssp.genericKubernetesResources(MWRS)
                  .inNamespace(NS)
                  .resource(mwrs("kube-system", "ssp-app-" + APP))
                  .dryRun()
                  .create())
          .hasMessageContaining("must run as ServiceAccount " + APP + "/ssp-app-" + APP);
      ssp.genericKubernetesResources(MWRS)
          .inNamespace(NS)
          .resource(mwrs(APP, "ssp-app-" + APP))
          .dryRun()
          .create();
      ssp.genericKubernetesResources(PLACEMENTS)
          .inNamespace(NS)
          .resource(placement)
          .dryRun()
          .create();
    }
  }

  @Test
  @Order(4)
  void fluxCannotWriteAnApplicationNamespaceFromFleetNp() {
    hub.putFile(
        "fleet-np",
        "applications/zz-e2e-escape.yaml",
        """
        apiVersion: v1
        kind: ConfigMap
        metadata: {name: e2e-escape, namespace: app-e2e-shop}
        data: {written-by: fleet-np}
        """,
        "e2e: try to write app-e2e-shop from fleet-np");
    hub.reconcileNow(client, "fleet-np");
    await("fleet-np-applications refused")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          String msg = readyMessage("fleet-np-applications");
          assertThat(msg).contains("forbidden").contains("flux-fleet");
        });
    assertThat(client.configMaps().inNamespace(NS).withName("e2e-escape").get()).isNull();

    hub.deleteFile("fleet-np", "applications/zz-e2e-escape.yaml", "e2e: remove escape attempt");
    hub.reconcileNow(client, "fleet-np");
    await("fleet-np-applications healthy again")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(
            () -> assertThat(readyMessage("fleet-np-applications")).startsWith("Applied revision"));
  }

  @SuppressWarnings("unchecked")
  private static String readyMessage(String kustomization) {
    var k =
        client
            .genericKubernetesResources(KUSTOMIZATIONS)
            .inNamespace("flux-system")
            .withName(kustomization)
            .get();
    var status = (java.util.Map<String, Object>) k.getAdditionalProperties().get("status");
    for (Object o : (List<Object>) status.getOrDefault("conditions", List.of())) {
      var c = (java.util.Map<String, Object>) o;
      if ("Ready".equals(c.get("type"))) {
        return String.valueOf(c.get("message"));
      }
    }
    return "";
  }

  @Test
  @Order(5)
  void removingTheFileDeletesEverythingButNotWhileReleaseBindingsExist() {
    var binding =
        Serialization.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"ReleaseBinding\",\"metadata\":{\"name\":\"api-dv\",\"namespace\":\""
                + NS
                + "\"},\"spec\":{\"environment\":\"dv\",\"release\":\"api-1\"}}",
            io.ssp.api.v1alpha1.ReleaseBinding.class);
    client.resource(binding).create();
    hub.deleteFile("fleet-np", FILE, "e2e: remove " + APP);
    hub.reconcileNow(client, "fleet-np");

    await("deletion waits for the release binding")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          Application a = app();
          assertThat(a).isNotNull();
          assertThat(a.getMetadata().getDeletionTimestamp()).isNotNull();
          assertThat(
                  Conditions.find(a.getStatus().conditions, Conditions.READY)
                      .orElseThrow()
                      .getMessage())
              .isEqualTo("Waiting: release bindings still exist in app-e2e-shop: api-dv");
        });
    assertThat(client.namespaces().withName(NS).get()).isNotNull();

    client.resource(binding).delete();
    await("application, works and namespaces removed")
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(app()).isNull();
          assertThat(client.namespaces().withName(NS).get()).isNull();
          assertThat(
                  client
                      .genericKubernetesResources(WORKS)
                      .inAnyNamespace()
                      .withLabel("ssp.io/application", APP)
                      .list()
                      .getItems())
              .isEmpty();
        });
    for (String c : CLUSTERS) {
      try (KubernetesClient k = onCluster(c)) {
        await("namespace gone from " + c)
            .atMost(Duration.ofMinutes(2))
            .pollInterval(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(k.namespaces().withName(APP).get()).isNull());
      }
    }
  }
}
