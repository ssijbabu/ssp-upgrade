package io.ssp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ComponentReleaseSpec;
import io.ssp.api.v1alpha1.ComponentSpec;
import io.ssp.api.v1alpha1.WorkloadSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReleaseCommandsTest {

  static ComponentRelease release() {
    ComponentRelease r = new ComponentRelease();
    r.setMetadata(
        new ObjectMetaBuilder()
            .withName("api-0123456789")
            .withNamespace("app-checkout")
            .withLabels(Map.of("ssp.io/component", "api"))
            .withUid("u-1")
            .build());
    ComponentReleaseSpec s = new ComponentReleaseSpec();
    s.component = "api";
    s.sourceCommit = "0123456789abcdef0123456789abcdef01234567";
    // The build module's section, frozen with the release (v1beta2).
    s.extensions.put(
        "build",
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper()
            .createObjectNode()
            .put("template", "dockerfile")
            .put("path", "services/api"));
    s.workload = new WorkloadSpec();
    s.workload.container = new WorkloadSpec.Container();
    s.workload.container.image = "localhost:5000/checkout/api@sha256:abc";
    r.setSpec(s);
    return r;
  }

  @Test
  void theExportedReleaseIsMarkedAndCarriesNoClusterState() {
    String yaml = ReleaseCommands.exported(release(), "np").replace("\"", "");
    assertThat(yaml)
        .contains("ssp.io/exported-from: np", "ssp.io/export-schema: 1")
        .contains("ssp.io/exported-image: localhost:5000/checkout/api@sha256:abc")
        .contains("sourceCommit: 0123456789abcdef0123456789abcdef01234567")
        .doesNotContain("uid:", "status:");
  }

  @Test
  void theBindingIsNewOrOnlyItsReleaseChanges() {
    String fresh = ReleaseCommands.binding(null, "app-checkout", "api", "pr", "api-1");
    assertThat(fresh).contains("name: api-pr", "namespace: app-checkout", "release: api-1");
    String kept =
        ReleaseCommands.binding(
            fresh + "  overrides:\n    parameters: {replicas: 3}\n",
            "app-checkout",
            "api",
            "pr",
            "api-2");
    assertThat(kept).contains("release: api-2", "replicas: 3").doesNotContain("api-1");
  }

  @Test
  void theTargetSaysWhichSchemasItReads(@TempDir Path repo) throws Exception {
    assertThat(ReleaseCommands.acceptedSchemas(repo)).isNull();
    Files.writeString(repo.resolve("schema.yaml"), "exportSchemas: [\"1\", \"2\"]\n");
    assertThat(ReleaseCommands.acceptedSchemas(repo)).isEqualTo("1,2");
  }

  @Test
  void aResourceIsExportedForProductionAndRetained() {
    assertThat(ReleaseCommands.resourceName("orders-db-te", "te", "pr")).isEqualTo("orders-db-pr");
    assertThat(ReleaseCommands.resourceName("orders-db", "te", "pr")).isEqualTo("orders-db-pr");
    // Resources are the resources module's kind; the CLI reads them as generic objects.
    var r = new io.fabric8.kubernetes.api.model.GenericKubernetesResource();
    r.setApiVersion("resources.ssp.io/v1beta2");
    r.setKind("Resource");
    r.setMetadata(
        new ObjectMetaBuilder().withName("orders-db-te").withNamespace("app-checkout").build());
    r.setAdditionalProperty("spec", Map.of("type", "postgres", "environment", "te"));
    String yaml =
        ReleaseCommands.exportedResource(r, "orders-db-pr", "app-checkout", "pr").replace("\"", "");
    assertThat(yaml)
        .contains(
            "name: orders-db-pr", "environment: pr", "deletionPolicy: Retain", "type: postgres");
  }
}
