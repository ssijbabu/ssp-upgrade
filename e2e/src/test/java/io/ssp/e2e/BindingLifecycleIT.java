package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan week 8 on the local hub: a binding's Ready follows the health of its clusters and Flux waits
 * for it; invalid overrides are refused at admission; Undeploy, Active and deletion.
 */
@Tag("pr")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BindingLifecycleIT {

  static final String APP = "e2e-life";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";
  static final String COMPONENT_FILE = "deploy/components/web.yaml";
  static final String DV_FILE = "deploy/bindings/dv/web.yaml";
  static final String GOOD_IMAGE = "nginxinc/nginx-unprivileged:1.29-alpine";

  static final ResourceDefinitionContext MWRS =
      ctx(
          "work.open-cluster-management.io",
          "v1alpha1",
          "ManifestWorkReplicaSet",
          "manifestworkreplicasets");
  static final ResourceDefinitionContext PLACEMENTS =
      ctx("cluster.open-cluster-management.io", "v1beta1", "Placement", "placements");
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

  static String component(String image) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: Component
    metadata: {name: web}
    spec: {type: web-service, parameters: {port: 8080}}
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

  static String binding(String state, String overrides) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: ReleaseBinding
    metadata: {name: web-dv}
    spec:
      component: web
      environment: dv
      state: %s
      overrides: %s
    """
        .formatted(state, overrides);
  }

  static final String OK_OVERRIDES = "{parameters: {resources: {cpu: 20m, memory: 64Mi}}}";

  @BeforeAll
  static void setUp() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(APP, COMPONENT_FILE, component(GOOD_IMAGE), "Add web");
    hub.putFile(APP, DV_FILE, binding("Active", OK_OVERRIDES), "web to dv");
    hub.putFile(
        "fleet",
        "np/" + APP_FILE,
        """
        apiVersion: ssp.io/v1alpha1
        kind: Application
        metadata: {name: e2e-life}
        spec:
          owner: {team: payments}
          clusterSets: [team-payments]
          repository: {url: "http://gitea-http.gitea.svc.cluster.local:3000/ssp/e2e-life.git"}
        """,
        "e2e: onboard " + APP);
    hub.reconcileNow(client, "fleet");
    await("web-dv ready")
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .until(() -> ready(binding()));
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    hub.deleteFile(APP, DV_FILE, "e2e: remove binding");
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

  static ReleaseBinding binding() {
    return client.resources(ReleaseBinding.class).inNamespace(NS).withName("web-dv").get();
  }

  static boolean ready(ReleaseBinding b) {
    return b != null
        && b.getStatus() != null
        && Conditions.isTrue(b.getStatus().conditions, Conditions.READY);
  }

  static String readyMessage(ReleaseBinding b) {
    return Conditions.find(b.getStatus().conditions, Conditions.READY)
        .map(c -> c.getMessage())
        .orElse("");
  }

  /** The application Kustomization's Ready condition: {status, message}. */
  @SuppressWarnings("unchecked")
  static String[] flux() {
    GenericKubernetesResource k =
        client
            .genericKubernetesResources(KUSTOMIZATIONS)
            .inNamespace(NS)
            .withName("application-dv")
            .get();
    for (Object o :
        (List<Object>)
            ((Map<String, Object>) k.getAdditionalProperties().get("status"))
                .getOrDefault("conditions", List.of())) {
      Map<String, Object> c = (Map<String, Object>) o;
      if ("Ready".equals(c.get("type"))) {
        return new String[] {String.valueOf(c.get("status")), String.valueOf(c.get("message"))};
      }
    }
    return new String[] {"", ""};
  }

  static KubernetesClient dv() {
    String kubeconfig =
        new String(
            Base64.getDecoder()
                .decode(
                    client
                        .secrets()
                        .inNamespace("payments-dv")
                        .withName("payments-dv-kubeconfig")
                        .get()
                        .getData()
                        .get("value")),
            StandardCharsets.UTF_8);
    return new KubernetesClientBuilder().withConfig(Config.fromKubeconfig(kubeconfig)).build();
  }

  static long pods() {
    try (KubernetesClient k = dv()) {
      return k
          .pods()
          .inNamespace(APP)
          .withLabel("ssp.io/component", "web")
          .list()
          .getItems()
          .stream()
          .filter(p -> p.getMetadata().getDeletionTimestamp() == null)
          .count();
    }
  }

  @Test
  @Order(1)
  void readyFollowsTheClustersHealthAndFluxWaitsForIt() {
    hub.putFile(
        APP,
        COMPONENT_FILE,
        // An image that exists but exits at once: the rollout never finishes. (A tag that does
        // not exist is refused at admission now, by the clusters' image policy.)
        component("busybox:1.37"),
        "web: broken image");
    await("binding not ready, cluster rolling out")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          ReleaseBinding b = binding();
          assertThat(ready(b)).isFalse();
          // The image exits at once: the rollout is Progressing, then Degraded (crash loop).
          assertThat(b.getStatus().clusters)
              .extracting(c -> c.state)
              .containsAnyOf("Progressing", "Degraded");
          assertThat(readyMessage(b)).startsWith("payments-dv ");
        });
    await("Flux not ready while the binding is not")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(flux()[0]).isNotEqualTo("True"));

    hub.putFile(APP, COMPONENT_FILE, component(GOOD_IMAGE), "web: fix image");
    await("ready again, and Flux too")
        .atMost(Duration.ofMinutes(6))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(ready(binding())).isTrue();
          hub.reconcileNow(client, "fleet");
          client
              .genericKubernetesResources(KUSTOMIZATIONS)
              .inNamespace(NS)
              .withName("application-dv")
              .edit(k -> {
                k.getMetadata()
                    .getAnnotations()
                    .put("reconcile.fluxcd.io/requestedAt", String.valueOf(System.nanoTime()));
                return k;
              });
          assertThat(flux()[0]).isEqualTo("True");
        });
  }

  @Test
  @Order(2)
  void anInvalidOverrideIsRefusedAtAdmission() {
    hub.putFile(
        APP, DV_FILE, binding("Active", "{parameters: {replicas: -1}}"), "web: invalid override");
    await("Flux reports the webhook's refusal")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(flux()[1])
                .contains("denied the request")
                .contains("overrides.parameters.replicas: must be at least 0"));
    assertThat(binding().getSpec().overrides.parameters.has("replicas"))
        .as("the binding kept its last valid overrides")
        .isFalse();
    hub.putFile(APP, DV_FILE, binding("Active", OK_OVERRIDES), "web: valid overrides again");
    await()
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(flux()[1]).doesNotContain("denied"));
  }

  @Test
  @Order(3)
  void undeployRemovesThePodsAndActiveBringsThemBack() {
    hub.putFile(APP, DV_FILE, binding("Undeploy", OK_OVERRIDES), "web: undeploy");
    await("pods gone, binding kept")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(
                  client.genericKubernetesResources(MWRS).inNamespace(NS).withName("web-dv").get())
              .isNull();
          assertThat(pods()).isZero();
          assertThat(binding()).isNotNull();
          assertThat(
                  Conditions.find(binding().getStatus().conditions, Conditions.READY)
                      .orElseThrow()
                      .getReason())
              .isEqualTo("Undeployed");
        });
    hub.putFile(APP, DV_FILE, binding("Active", OK_OVERRIDES), "web: active again");
    await("pods back")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(ready(binding())).isTrue();
          assertThat(pods()).isEqualTo(1);
        });
  }

  @Test
  @Order(4)
  void deletingTheBindingRemovesItsDelivery() {
    hub.deleteFile(APP, DV_FILE, "web: stop dv");
    await("binding, placement, replica set and pods gone")
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(binding()).isNull();
          assertThat(
                  client.genericKubernetesResources(MWRS).inNamespace(NS).withName("web-dv").get())
              .isNull();
          assertThat(
                  client
                      .genericKubernetesResources(PLACEMENTS)
                      .inNamespace(NS)
                      .withName("web-dv")
                      .get())
              .isNull();
          assertThat(pods()).isZero();
        });
  }
}
