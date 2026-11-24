package io.ssp.e2e;

import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The application API's schema and CEL rules, checked by the hub's API server (server-side dry run,
 * nothing is stored): every fixture and sample is accepted, every invalid example is refused with
 * its expected message (the {@code # expect:} line at the top of the file).
 */
@Tag("pr")
class ApiValidationIT {

  /** Namespaced kinds are checked in this namespace. */
  static final String NAMESPACE = "app-e2e-validation";

  private static KubernetesClient client;

  @BeforeAll
  static void connect() {
    client = new LocalHub().client();
    client
        .namespaces()
        .resource(
            new NamespaceBuilder().withNewMetadata().withName(NAMESPACE).endMetadata().build())
        .serverSideApply();
  }

  @AfterAll
  static void close() {
    if (client != null) {
      client.namespaces().withName(NAMESPACE).delete();
      client.close();
    }
  }

  static Path root() {
    return Path.of(System.getProperty("ssp.e2e.root", "..")).toAbsolutePath().normalize();
  }

  static Stream<Path> validFiles() throws IOException {
    Path r = root();
    return Stream.of(
            "fixtures/platform/component-types",
            "fixtures/platform/traits",
            "fixtures/platform/application-types",
            "config/samples")
        .flatMap(d -> list(r.resolve(d)));
  }

  static Stream<Path> invalidFiles() throws IOException {
    return list(root().resolve("e2e/src/test/resources/api/invalid"));
  }

  private static Stream<Path> list(Path dir) {
    try (Stream<Path> s = Files.list(dir)) {
      return s.filter(p -> p.toString().endsWith(".yaml")).sorted().toList().stream();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static List<GenericKubernetesResource> read(Path file) throws IOException {
    List<GenericKubernetesResource> out = new java.util.ArrayList<>();
    for (String doc : Files.readString(file).split("(?m)^---\\s*$")) {
      if (doc.lines().anyMatch(l -> l.startsWith("kind:"))) {
        out.add(Serialization.unmarshal(doc, GenericKubernetesResource.class));
      }
    }
    return out;
  }

  private static void dryRunCreate(GenericKubernetesResource r) {
    if (isNamespaced(r)) {
      r.getMetadata().setNamespace(NAMESPACE);
    }
    client.resource(r).dryRun().create();
  }

  private static boolean isNamespaced(HasMetadata r) {
    return List.of("Component", "Workload", "ComponentRelease", "ReleaseBinding")
        .contains(r.getKind());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("validFiles")
  void acceptsFixturesAndSamples(Path file) throws IOException {
    for (GenericKubernetesResource r : read(file)) {
      // Cluster kinds are covered by ClusterProvisioningIT (and may only be created through Git).
      if (r.getApiVersion().startsWith("ssp.io/")
          && !List.of("ClusterType", "KubernetesCluster").contains(r.getKind())) {
        // Apply, not create: Flux has applied the platform fixtures already.
        if (isNamespaced(r)) {
          r.getMetadata().setNamespace(NAMESPACE);
        }
        client.resource(r).dryRun().fieldManager("ssp-e2e").forceConflicts().serverSideApply();
      }
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidFiles")
  void refusesInvalidObjectsWithAClearMessage(Path file) throws IOException {
    String expect =
        Files.readAllLines(file).stream()
            .filter(l -> l.startsWith("# expect:"))
            .map(l -> l.substring("# expect:".length()).trim())
            .findFirst()
            .orElseThrow(() -> new AssertionError(file + " has no '# expect:' line"));
    GenericKubernetesResource r = read(file).getFirst();
    assertThatThrownBy(() -> dryRunCreate(r))
        .isInstanceOf(KubernetesClientException.class)
        .hasMessageContaining(expect);
  }

  @Test
  void aComponentReleaseCannotChange() throws IOException {
    GenericKubernetesResource release =
        Serialization.unmarshal(
            """
            apiVersion: ssp.io/v1alpha1
            kind: ComponentRelease
            metadata: {name: e2e-immutable}
            spec:
              component: x
              componentType: {name: web-service, spec: {workloadType: deployment}}
              workload: {component: x, container: {image: "nginx:1"}}
            """,
            GenericKubernetesResource.class);
    release.getMetadata().setNamespace(NAMESPACE);
    var created = client.resource(release).create();
    try {
      @SuppressWarnings("unchecked")
      var workload =
          (java.util.Map<String, Object>)
              ((java.util.Map<String, Object>) created.getAdditionalProperties().get("spec"))
                  .get("workload");
      workload.put("container", java.util.Map.of("image", "nginx:2"));
      assertThatThrownBy(() -> client.resource(created).dryRun().update())
          .isInstanceOf(KubernetesClientException.class)
          .hasMessageContaining("a ComponentRelease cannot change");
    } finally {
      client.resource(created).delete();
    }
    assertThat(created.getMetadata().getName()).isEqualTo("e2e-immutable");
  }
}
