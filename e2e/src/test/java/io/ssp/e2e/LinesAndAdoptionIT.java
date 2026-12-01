package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBindingBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Plan week 21 exit check: two release lines run side by side in one environment, and a workload in
 * an existing namespace is adopted read-only (reported, never changed).
 */
@Tag("pr")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LinesAndAdoptionIT {

  static final String APP = "e2e-lines";
  static final String NS = "app-" + APP;
  static final String APP_FILE = "applications/" + APP + ".yaml";
  static final String CLUSTER = "payments-dv";
  static final String LEGACY = "e2e-legacy";

  static LocalHub hub;
  static KubernetesClient client;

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
      endpoints: {http: {type: HTTP, port: 8080}}
    """
        .formatted(image);
  }

  static String latest() {
    Component c = client.resources(Component.class).inNamespace(NS).withName("web").get();
    return c.getStatus().latestRelease;
  }

  @BeforeAll
  static void onboard() {
    hub = new LocalHub();
    client = hub.client();
    hub.createRepo(APP);
    hub.putFile(
        APP,
        "deploy/components/web.yaml",
        component("nginxinc/nginx-unprivileged:1.29-alpine"),
        "web v1");
    hub.putFile(
        "fleet",
        "np/" + APP_FILE,
        """
        apiVersion: ssp.io/v1alpha1
        kind: Application
        metadata: {name: %s}
        spec:
          owner: {team: payments, groups: [sg-e2e]}
          clusterSets: [team-payments]
          repository: {url: http://gitea-http.gitea.svc.cluster.local:3000/ssp/%s.git}
        """
            .formatted(APP, APP),
        "e2e: onboard " + APP);
    hub.reconcileNow(client, "fleet");
    await()
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> latest() != null);
  }

  @AfterAll
  static void cleanUp() {
    if (hub == null) {
      return;
    }
    for (String f : new String[] {"web-v1.yaml", "web-v2.yaml", "web-adopted.yaml"}) {
      hub.deleteFile(APP, "deploy/bindings/dv/" + f, "e2e: remove");
    }
    await()
        .atMost(Duration.ofMinutes(4))
        .pollInterval(Duration.ofSeconds(10))
        .ignoreExceptions()
        .until(() -> {
          client.resources(ReleaseBinding.class).inNamespace(NS).delete();
          return client.resources(ReleaseBinding.class).inNamespace(NS).list().getItems().isEmpty();
        });
    hub.deleteFile("fleet", "np/" + APP_FILE, "e2e: remove " + APP);
    hub.reconcileNow(client, "fleet");
    await()
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> client.namespaces().withName(NS).get() == null);
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      c.namespaces().withName(LEGACY).delete();
    }
    hub.deleteRepo(APP);
    client.close();
  }

  static String line(String name, String release) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: ReleaseBinding
    metadata: {name: web-%s}
    spec: {component: web, environment: dv, release: %s, line: %s}
    """
        .formatted(name, release, name);
  }

  static boolean ready(String binding) {
    ReleaseBinding b =
        client.resources(ReleaseBinding.class).inNamespace(NS).withName(binding).get();
    return b != null && Conditions.isTrue(b.getStatus().conditions, Conditions.READY);
  }

  @Test
  @Order(1)
  void twoReleaseLinesRunSideBySide() {
    String v1 = latest();
    hub.putFile(
        APP, "deploy/components/web.yaml", component("nginxinc/nginx-unprivileged:1.29"), "web v2");
    await()
        .atMost(Duration.ofMinutes(5))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> !v1.equals(latest()));
    String v2 = latest();
    hub.putFile(APP, "deploy/bindings/dv/web-v1.yaml", line("v1", v1), "line v1");
    hub.putFile(APP, "deploy/bindings/dv/web-v2.yaml", line("v2", v2), "line v2");
    await("both lines Ready")
        .atMost(Duration.ofMinutes(8))
        .pollInterval(Duration.ofSeconds(5))
        .ignoreExceptions()
        .until(() -> ready("web-v1") && ready("web-v2"));
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      assertThat(
              c.apps()
                  .deployments()
                  .inNamespace(APP)
                  .withName("web-v1")
                  .get()
                  .getSpec()
                  .getTemplate()
                  .getSpec()
                  .getContainers()
                  .getFirst()
                  .getImage())
          .contains("1.29-alpine");
      assertThat(
              c.apps()
                  .deployments()
                  .inNamespace(APP)
                  .withName("web-v2")
                  .get()
                  .getSpec()
                  .getTemplate()
                  .getSpec()
                  .getContainers()
                  .getFirst()
                  .getImage())
          .contains(":1.29");
    }
  }

  @Test
  @Order(2)
  void anExistingNamespaceIsAdoptedReadOnly() {
    try (KubernetesClient c = hub.cluster(CLUSTER)) {
      // What a team ran before SSP: a Deployment named like the component, in its own namespace.
      c.resource(new NamespaceBuilder().withNewMetadata().withName(LEGACY).endMetadata().build())
          .serverSideApply();
      Deployment legacy =
          new DeploymentBuilder()
              .withNewMetadata()
              .withName("web")
              .withNamespace(LEGACY)
              .withLabels(Map.of("app", "web"))
              .endMetadata()
              .withNewSpec()
              .withReplicas(1)
              .withNewSelector()
              .withMatchLabels(Map.of("app", "web"))
              .endSelector()
              .withNewTemplate()
              .withNewMetadata()
              .withLabels(Map.of("app", "web"))
              .endMetadata()
              .withNewSpec()
              .addNewContainer()
              .withName("web")
              .withImage("nginxinc/nginx-unprivileged:1.29-alpine")
              .endContainer()
              .endSpec()
              .endTemplate()
              .endSpec()
              .build();
      c.resource(legacy).create();
      // The platform grants the application's executor edit in the adopted namespace: OCM v1.4
      // checks create/update/patch/get for every manifest, ReadOnly ones included. The work
      // still only reads (checked below).
      c.resource(
              new RoleBindingBuilder()
                  .withNewMetadata()
                  .withName("ssp-adopt-" + APP)
                  .withNamespace(LEGACY)
                  .endMetadata()
                  .withNewRoleRef("rbac.authorization.k8s.io", "ClusterRole", "edit")
                  .addNewSubject()
                  .withKind("ServiceAccount")
                  .withName("ssp-app-" + APP)
                  .withNamespace(APP)
                  .endSubject()
                  .build())
          .create();
      long generation =
          c.apps()
              .deployments()
              .inNamespace(LEGACY)
              .withName("web")
              .get()
              .getMetadata()
              .getGeneration();

      hub.putFile(
          APP,
          "deploy/bindings/dv/web-adopted.yaml",
          """
          apiVersion: ssp.io/v1alpha1
          kind: ReleaseBinding
          metadata: {name: web-adopted}
          spec: {component: web, environment: dv, adopt: {namespace: %s}}
          """
              .formatted(LEGACY),
          "adopt the legacy web");
      await("adopted and reported Ready")
          .atMost(Duration.ofMinutes(6))
          .pollInterval(Duration.ofSeconds(5))
          .ignoreExceptions()
          .until(() -> ready("web-adopted"));
      Deployment after = c.apps().deployments().inNamespace(LEGACY).withName("web").get();
      assertThat(after.getMetadata().getGeneration()).as("not changed").isEqualTo(generation);
      assertThat(after.getMetadata().getLabels()).doesNotContainKey("ssp.io/component");
    }
  }
}
