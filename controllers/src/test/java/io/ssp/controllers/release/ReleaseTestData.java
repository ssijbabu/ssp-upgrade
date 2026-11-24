package io.ssp.controllers.release;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ClusterTrait;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.api.v1alpha1.Workload;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The platform fixtures and a checkout-api component, for release and binding tests. */
final class ReleaseTestData {

  static <T> T fixture(String path, Class<T> type) {
    try {
      return Serialization.unmarshal(Files.readString(Path.of("..").resolve(path)), type);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static ClusterComponentType webService() {
    ClusterComponentType t =
        fixture("fixtures/platform/component-types/web-service.yaml", ClusterComponentType.class);
    t.getMetadata().setGeneration(1L);
    return t;
  }

  static ClusterTrait autoscaler() {
    ClusterTrait t = fixture("fixtures/platform/traits/autoscaler.yaml", ClusterTrait.class);
    t.getMetadata().setGeneration(1L);
    return t;
  }

  static Component component() {
    return Serialization.unmarshal(
        """
        apiVersion: ssp.io/v1alpha1
        kind: Component
        metadata: {name: checkout-api, namespace: app-checkout, uid: c-1, generation: 1}
        spec:
          type: web-service
          parameters: {port: 8080}
          traits: [{name: autoscaler, parameters: {minReplicas: 2, maxReplicas: 4}}]
        """,
        Component.class);
  }

  static Workload workload(String image) {
    return Serialization.unmarshal(
        """
        apiVersion: ssp.io/v1alpha1
        kind: Workload
        metadata: {name: checkout-api, namespace: app-checkout}
        spec:
          component: checkout-api
          container: {image: "%s"}
          endpoints: {http: {type: HTTP, port: 8080, visibility: [project]}}
        """
            .formatted(image),
        Workload.class);
  }

  static void platform(KubernetesClient client) {
    client.resource(webService()).create();
    client.resource(autoscaler()).create();
    client
        .resource(
            Serialization.unmarshal(
                """
                apiVersion: ssp.io/v1alpha1
                kind: Environment
                metadata: {name: dv}
                spec: {stack: np, gateway: {name: gw, namespace: gw, host: dv.local}}
                """,
                Environment.class))
        .create();
    Application app =
        Serialization.unmarshal(
            """
            apiVersion: ssp.io/v1alpha1
            kind: Application
            metadata: {name: checkout}
            spec: {owner: {team: payments}, clusterSets: [team-payments]}
            """,
            Application.class);
    app = client.resource(app).create();
    app.setStatus(new io.ssp.api.v1alpha1.ApplicationStatus());
    app.getStatus().boundClusterSets = java.util.List.of("team-payments");
    client.resource(app).updateStatus();
  }

  private ReleaseTestData() {}
}
