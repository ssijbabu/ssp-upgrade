package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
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
 * Plan week 9 on the local hub. Exit check: a te binding is rejected while the release is unhealthy
 * in dv, and accepted once it is healthy. Every write comes from Git through Flux, so this also
 * shows the webhook applies to Flux; refusals appear in Flux's status.
 */
@Tag("pr")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PromotionIT {

  static final String APP = "e2e-promo";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";
  static final String COMPONENT_FILE = "deploy/components/web.yaml";
  static final String DV_FILE = "deploy/bindings/dv/web.yaml";
  static final String TE_FILE = "deploy/bindings/te/web.yaml";

  static final ResourceDefinitionContext KUSTOMIZATIONS =
      ctx("kustomize.toolkit.fluxcd.io", "v1", "Kustomization", "kustomizations");
  static final ResourceDefinitionContext WORKS =
      ctx("work.open-cluster-management.io", "v1", "ManifestWork", "manifestworks");

  private static LocalHub hub;
  private static KubernetesClient client;
  private static String release;

  static ResourceDefinitionContext ctx(String g, String v, String k, String p) {
    return new ResourceDefinitionContext.Builder()
        .withGroup(g)
        .withVersion(v)
        .withKind(k)
        .withPlural(p)
        .withNamespaced(true)
        .build();
  }

  static String dvBinding(String memory) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: ReleaseBinding
    metadata: {name: web-dv}
    spec:
      component: web
      environment: dv
      overrides: {parameters: {resources: {cpu: 20m, memory: %s}}}
    """
        .formatted(memory);
  }

  static String teBinding(String release) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: ReleaseBinding
    metadata: {name: web-te}
    spec:
      component: web
      environment: te
      release: %s
      overrides: {parameters: {resources: {cpu: 20m, memory: 64Mi}}}
      rollout: {type: Progressive, progressive: {maxConcurrency: 1}}
    """
        .formatted(release);
  }

  @BeforeAll
  static void setUp() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(
        APP,
        COMPONENT_FILE,
        """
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
          container: {image: nginxinc/nginx-unprivileged:1.29-alpine}
          endpoints: {http: {type: HTTP, port: 8080, visibility: [project]}}
        """,
        "Add web");
    hub.putFile(APP, DV_FILE, dvBinding("64Mi"), "web to dv");
    hub.putFile(
        "fleet",
        "np/" + APP_FILE,
        """
        apiVersion: ssp.io/v1alpha1
        kind: Application
        metadata: {name: e2e-promo}
        spec:
          owner: {team: payments}
          clusterSets: [team-payments, shared-te]
          repository: {url: "http://gitea-http.gitea.svc.cluster.local:3000/ssp/e2e-promo.git"}
        """,
        "e2e: onboard " + APP);
    hub.reconcileNow(client, "fleet");
    await("web-dv ready")
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .until(() -> ready(binding("web-dv")));
    release = binding("web-dv").getStatus().release;
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    hub.deleteFile(APP, TE_FILE, "e2e: remove te");
    hub.deleteFile(APP, DV_FILE, "e2e: remove dv");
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

  static ReleaseBinding binding(String name) {
    return client.resources(ReleaseBinding.class).inNamespace(NS).withName(name).get();
  }

  static boolean ready(ReleaseBinding b) {
    return b != null
        && b.getStatus() != null
        && Conditions.isTrue(b.getStatus().conditions, Conditions.READY);
  }

  @SuppressWarnings("unchecked")
  static String fluxMessage(String env) {
    GenericKubernetesResource k =
        client
            .genericKubernetesResources(KUSTOMIZATIONS)
            .inNamespace(NS)
            .withName("application-" + env)
            .get();
    for (Object o :
        (List<Object>)
            ((Map<String, Object>) k.getAdditionalProperties().get("status"))
                .getOrDefault("conditions", List.of())) {
      Map<String, Object> c = (Map<String, Object>) o;
      if ("Ready".equals(c.get("type"))) {
        return String.valueOf(c.get("message"));
      }
    }
    return "";
  }

  @Test
  @Order(1)
  void aTeBindingForAReleaseThatDoesNotRunInDvIsRefused() {
    hub.putFile(APP, TE_FILE, teBinding("web-0000000000"), "te: a release dv never ran");
    await("refused, and Flux says why")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(fluxMessage("te"))
                .contains("denied the request")
                .contains(
                    "release web-0000000000 cannot be promoted to te: no dv binding runs it"));
    assertThat(binding("web-te")).isNull();

    // Flux applies the repository as a whole: until the refused file is gone, nothing else applies.
    hub.deleteFile(APP, TE_FILE, "te: remove the refused binding");
    await("Flux applies the repository again")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(fluxMessage("te"))
                .satisfiesAnyOf(
                    m -> assertThat(m).startsWith("Applied revision"),
                    m -> assertThat(m).contains("not found")));
  }

  @Test
  @Order(2)
  void aTeBindingIsRefusedWhileTheReleaseIsUnhealthyInDvAndAcceptedOnceItIsHealthy() {
    // dv unhealthy with the same release: the quota cannot fit 16Gi, so the rollout cannot finish.
    hub.putFile(APP, DV_FILE, dvBinding("16Gi"), "dv: too much memory");
    await("dv not ready")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          ReleaseBinding dv = binding("web-dv");
          assertThat(dv.getStatus().release).isEqualTo(release);
          assertThat(ready(dv)).isFalse();
        });

    hub.putFile(APP, TE_FILE, teBinding(release), "te: promote " + release);
    await("refused while dv is unhealthy")
        .atMost(Duration.ofMinutes(3))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(fluxMessage("te"))
                .contains(
                    "release " + release + " cannot be promoted to te: it is not healthy in dv"));
    assertThat(binding("web-te")).isNull();

    hub.putFile(APP, DV_FILE, dvBinding("64Mi"), "dv: fix memory");
    await("accepted and ready on both te clusters")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          ReleaseBinding te = binding("web-te");
          assertThat(te).isNotNull();
          assertThat(te.getStatus().release).isEqualTo(release);
          assertThat(ready(te)).as("%s", te.getStatus().conditions).isTrue();
          assertThat(te.getStatus().clusters)
              .extracting(c -> c.name)
              .containsExactly("payments-te", "shared-te");
        });
  }

  @Test
  @Order(3)
  @SuppressWarnings("unchecked")
  void theProgressiveRolloutReachedOneTeClusterAtATime() {
    List<GenericKubernetesResource> works =
        client
            .genericKubernetesResources(WORKS)
            .inAnyNamespace()
            .withLabel("work.open-cluster-management.io/manifestworkreplicaset", NS + ".web-te")
            .list()
            .getItems();
    assertThat(works).hasSize(2);
    works.sort(Comparator.comparing(w -> w.getMetadata().getCreationTimestamp()));
    // The second cluster's work was only created after the first cluster's was available.
    Map<String, Object> st =
        (Map<String, Object>) works.getFirst().getAdditionalProperties().get("status");
    String firstAvailable =
        ((List<Map<String, Object>>) st.get("conditions"))
            .stream()
                .filter(c -> "Available".equals(c.get("type")))
                .map(c -> String.valueOf(c.get("lastTransitionTime")))
                .findFirst()
                .orElseThrow();
    Instant secondCreated = Instant.parse(works.get(1).getMetadata().getCreationTimestamp());
    assertThat(secondCreated).isAfterOrEqualTo(Instant.parse(firstAvailable));
    assertThat(binding("web-te").getStatus().history)
        .extracting(h -> h.release)
        .containsExactly(release);
  }

  @Test
  @Order(4)
  void developersCannotPushToAProtectedMain() {
    // hack/app-repo.sh protects main of application repositories: changes go through reviewed pull
    // requests.
    int status =
        hub.putFileAsDeveloper("checkout", "deploy/direct-push.yaml", "x: 1\n", "e2e: direct push");
    assertThat(status).isIn(403, 422);
  }
}
