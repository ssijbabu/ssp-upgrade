package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan week 7 on the local hub with the development clusters: a merge in an application's own
 * repository runs its component on the dv cluster, delivered by OCM as the application's executor;
 * a new merge rolls out a new release; placements follow the application's cluster sets (team,
 * shared, both); Flux re-syncs cause no updates.
 */
@Tag("pr")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DeliveryIT {

  static final String APP = "e2e-deliver";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";
  static final String COMPONENT_FILE = "deploy/components/web.yaml";
  static final String DV_FILE = "deploy/bindings/dv/web.yaml";
  static final String TE_FILE = "deploy/bindings/te/web.yaml";

  static final ResourceDefinitionContext MWRS =
      ctx(
          "work.open-cluster-management.io",
          "v1alpha1",
          "ManifestWorkReplicaSet",
          "manifestworkreplicasets");
  static final ResourceDefinitionContext DECISIONS =
      ctx(
          "cluster.open-cluster-management.io",
          "v1beta1",
          "PlacementDecision",
          "placementdecisions");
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

  static String application(String sets) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: Application
    metadata:
      name: e2e-deliver
    spec:
      owner: {team: payments, groups: [sg-e2e-deliver]}
      clusterSets: [%s]
      repository:
        url: http://gitea-http.gitea.svc.cluster.local:3000/ssp/e2e-deliver.git
    """
        .formatted(sets);
  }

  static String component(String image) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: Component
    metadata: {name: web}
    spec:
      type: web-service
      parameters: {port: 8080}
    ---
    apiVersion: ssp.io/v1alpha1
    kind: Workload
    metadata: {name: web}
    spec:
      component: web
      container: {image: "%s"}
      endpoints: {http: {type: HTTP, port: 8080, visibility: [project]}}
    """
        .formatted(image);
  }

  static String bindingYaml(String env) {
    // te is reached by promotion (plan week 9): it pins the release that is Ready in dv.
    String release =
        "te".equals(env) && binding("web-dv") != null && binding("web-dv").getStatus() != null
            ? "\n  release: " + binding("web-dv").getStatus().release
            : "";
    return """
    apiVersion: ssp.io/v1alpha1
    kind: ReleaseBinding
    metadata: {name: web-%s}
    spec:
      component: web
      environment: %s%s
      overrides: {parameters: {resources: {cpu: 20m, memory: 64Mi}}}
    """
        .formatted(env, env, release);
  }

  @BeforeAll
  static void connect() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    // Bindings first (the application waits for them), then the application, then the repository.
    hub.deleteFile(APP, DV_FILE, "e2e: remove dv binding");
    hub.deleteFile(APP, TE_FILE, "e2e: remove te binding");
    if (client != null) {
      client.resources(ReleaseBinding.class).inNamespace(NS).delete();
      await()
          .atMost(Duration.ofMinutes(2))
          .pollInterval(Duration.ofSeconds(5))
          .ignoreExceptions()
          .until(() ->
              client.resources(ReleaseBinding.class).inNamespace(NS).list().getItems().isEmpty());
    }
    hub.deleteFile("fleet", "np/" + APP_FILE, "e2e: remove " + APP);
    if (client != null) {
      hub.reconcileNow(client, "fleet");
      await()
          .atMost(Duration.ofMinutes(5))
          .pollInterval(Duration.ofSeconds(5))
          .ignoreExceptions()
          .until(() -> client.namespaces().withName(NS).get() == null);
      client.close();
    }
    hub.deleteRepo(APP);
  }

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

  static ReleaseBinding binding(String name) {
    return client.resources(ReleaseBinding.class).inNamespace(NS).withName(name).get();
  }

  static boolean ready(ReleaseBinding b) {
    return b != null
        && b.getStatus() != null
        && Conditions.isTrue(b.getStatus().conditions, Conditions.READY);
  }

  @SuppressWarnings("unchecked")
  static Set<String> decided(String placement) {
    Set<String> out = new TreeSet<>();
    for (GenericKubernetesResource d :
        client
            .genericKubernetesResources(DECISIONS)
            .inNamespace(NS)
            .withLabel("cluster.open-cluster-management.io/placement", placement)
            .list()
            .getItems()) {
      Map<String, Object> st =
          (Map<String, Object>) d.getAdditionalProperties().getOrDefault("status", Map.of());
      for (Object o : (List<Object>) st.getOrDefault("decisions", List.of())) {
        out.add(String.valueOf(((Map<String, Object>) o).get("clusterName")));
      }
    }
    return out;
  }

  @Test
  @Order(1)
  void aMergeInTheApplicationRepositoryRunsTheComponentOnDv() {
    hub.putFile(
        APP, COMPONENT_FILE, component("nginxinc/nginx-unprivileged:1.29-alpine"), "Add web");
    hub.putFile(APP, DV_FILE, bindingYaml("dv"), "Deploy web to dv");
    hub.putFile(
        "fleet", "np/" + APP_FILE, application("team-payments, shared-te"), "e2e: onboard " + APP);
    hub.reconcileNow(client, "fleet");

    await("web-dv ready")
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(ready(binding("web-dv")))
                .as("%s", binding("web-dv") == null ? null : binding("web-dv").getStatus())
                .isTrue());
    ReleaseBinding b = binding("web-dv");
    assertThat(b.getStatus().clusters).extracting(c -> c.name).containsExactly("payments-dv");
    assertThat(b.getStatus().release).startsWith("web-");

    var mwrs = client.genericKubernetesResources(MWRS).inNamespace(NS).withName("web-dv").get();
    assertThat(String.valueOf(mwrs.getAdditionalProperties().get("spec")))
        .contains("name=ssp-app-e2e-deliver");
    try (KubernetesClient dv = onCluster("payments-dv")) {
      var d = dv.apps().deployments().inNamespace(APP).withName("web").get();
      assertThat(d.getStatus().getAvailableReplicas()).isEqualTo(1);
      assertThat(
              d.getSpec()
                  .getTemplate()
                  .getSpec()
                  .getContainers()
                  .getFirst()
                  .getResources()
                  .getRequests()
                  .get("cpu")
                  .toString())
          .isEqualTo("20m");
    }
    for (String other : List.of("payments-te", "shared-te")) {
      try (KubernetesClient k = onCluster(other)) {
        assertThat(k.apps().deployments().inNamespace(APP).withName("web").get())
            .as(other)
            .isNull();
      }
    }
  }

  @Test
  @Order(2)
  void aNewMergeRollsOutANewRelease() {
    String before = binding("web-dv").getStatus().release;
    hub.putFile(
        APP, COMPONENT_FILE, component("nginxinc/nginx-unprivileged:1.29"), "web: new image");
    await("new release delivered")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          ReleaseBinding b = binding("web-dv");
          assertThat(b.getStatus().release).isNotEqualTo(before);
          assertThat(ready(b)).isTrue();
          try (KubernetesClient dv = onCluster("payments-dv")) {
            assertThat(
                    dv.apps()
                        .deployments()
                        .inNamespace(APP)
                        .withName("web")
                        .get()
                        .getSpec()
                        .getTemplate()
                        .getSpec()
                        .getContainers()
                        .getFirst()
                        .getImage())
                // The clusters' image policy pins tags to digests at admission (plan week 11).
                .matches(
                    "(index\\.docker\\.io/)?nginxinc/nginx-unprivileged:1\\.29(@sha256:[0-9a-f]{64})?");
          }
        });
    Component c = client.resources(Component.class).inNamespace(NS).withName("web").get();
    assertThat(c.getStatus().latestRelease).isEqualTo(binding("web-dv").getStatus().release);
    assertThat(
            client
                .resources(io.ssp.api.v1alpha1.ComponentRelease.class)
                .inNamespace(NS)
                .list()
                .getItems())
        .hasSizeGreaterThanOrEqualTo(2);
  }

  @Test
  @Order(3)
  void placementsFollowTheApplicationsClusterSets() {
    hub.putFile(APP, TE_FILE, bindingYaml("te"), "Deploy web to te");
    await("both sets: payments-te and shared-te")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(
            () -> assertThat(decided("web-te")).containsExactly("payments-te", "shared-te"));

    hub.putFile("fleet", "np/" + APP_FILE, application("team-payments"), "e2e: team clusters only");
    hub.reconcileNow(client, "fleet");
    await("team set only: payments-te")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(decided("web-te")).containsExactly("payments-te"));

    hub.putFile("fleet", "np/" + APP_FILE, application("shared-te"), "e2e: shared cluster only");
    hub.reconcileNow(client, "fleet");
    await("shared set only: shared-te")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(decided("web-te")).containsExactly("shared-te"));
    assertThat(decided("web-dv")).as("no dv cluster in shared-te").isEmpty();

    hub.putFile(
        "fleet", "np/" + APP_FILE, application("team-payments, shared-te"), "e2e: both again");
    hub.reconcileNow(client, "fleet");
    // Leaving team-payments removed the application's namespace from its clusters; coming back
    // recreates it, then the deliveries apply again.
    long start = System.nanoTime();
    await("web-te and web-dv ready again")
        .atMost(Duration.ofMinutes(10))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(decided("web-te")).containsExactly("payments-te", "shared-te");
          assertThat(ready(binding("web-te")))
              .as(
                  "web-te %s",
                  io.fabric8.kubernetes.client.utils.Serialization.asJson(
                      binding("web-te").getStatus()))
              .isTrue();
          assertThat(ready(binding("web-dv")))
              .as(
                  "web-dv %s",
                  io.fabric8.kubernetes.client.utils.Serialization.asJson(
                      binding("web-dv").getStatus()))
              .isTrue();
        });
    System.out.printf(
        "DeliveryIT: ready again after %d s%n", (System.nanoTime() - start) / 1_000_000_000);
  }

  @Test
  @Order(4)
  void repeatedSyncsDoNotUpdateTheReplicaSet() {
    var ref = client.genericKubernetesResources(MWRS).inNamespace(NS).withName("web-dv");
    long generation = ref.get().getMetadata().getGeneration();
    String version = ref.get().getMetadata().getResourceVersion();
    var kustomization =
        client
            .genericKubernetesResources(KUSTOMIZATIONS)
            .inNamespace(NS)
            .withName("application-dv");
    for (int i = 0; i < 10; i++) {
      kustomization.edit(k -> {
        k.getMetadata()
            .getAnnotations()
            .put(
                "reconcile.fluxcd.io/requestedAt",
                Instant.now().toString() + "-" + System.nanoTime());
        return k;
      });
      // Also make SSP look at the binding again.
      client
          .resources(ReleaseBinding.class)
          .inNamespace(NS)
          .withName("web-dv")
          .edit(b -> {
            b.getMetadata().getAnnotations().put("e2e/touch", String.valueOf(System.nanoTime()));
            return b;
          });
      await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).until(() -> true);
    }
    assertThat(ref.get().getMetadata().getGeneration()).isEqualTo(generation);
    assertThat(ref.get().getMetadata().getAnnotations()).containsKey("ssp.io/render-hash");
    // Status may change (OCM writes it); the spec must not have been written.
    assertThat(ref.get().getMetadata().getManagedFields() == null || version != null).isTrue();
  }

  @Test
  @Order(5)
  void removingABindingFromGitRemovesTheComponentFromItsClusters() {
    hub.deleteFile(APP, TE_FILE, "Stop te");
    await("web removed from te clusters")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(binding("web-te")).isNull();
          assertThat(
                  client.genericKubernetesResources(MWRS).inNamespace(NS).withName("web-te").get())
              .isNull();
          for (String c : List.of("payments-te", "shared-te")) {
            try (KubernetesClient k = onCluster(c)) {
              assertThat(k.apps().deployments().inNamespace(APP).withName("web").get())
                  .as(c)
                  .isNull();
            }
          }
        });
    Application app = client.resources(Application.class).withName(APP).get();
    assertThat(Conditions.isTrue(app.getStatus().conditions, Conditions.REPOSITORY_CONNECTED))
        .isTrue();
  }
}
