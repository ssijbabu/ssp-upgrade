package io.ssp.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ClusterTrait;
import io.ssp.api.v1alpha1.ClusterTraitSpec;
import io.ssp.template.Schemas;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScaffoldTest {

  static <T> T fixture(String path, Class<T> type) throws IOException {
    return ComponentCommands.YAML.readValue(Files.readString(Path.of("..").resolve(path)), type);
  }

  @Test
  void generatesAValidComponentWithTraits() throws IOException {
    ClusterComponentType type =
        fixture("fixtures/platform/component-types/web-service.yaml", ClusterComponentType.class);
    ClusterTraitSpec autoscaler =
        fixture("template/src/test/fixtures/autoscaler.yaml", ClusterTrait.class).getSpec();

    String yaml =
        Scaffold.component(
            "checkout-api",
            "checkout",
            "web-service",
            type.getSpec(),
            Map.of("autoscaler", autoscaler));
    List<JsonNode> docs =
        ComponentCommands.YAML
            .readValues(ComponentCommands.YAML.createParser(yaml), JsonNode.class)
            .readAll();

    assertThat(docs)
        .extracting(d -> d.get("kind").asText())
        .containsExactly("Component", "Workload");
    JsonNode spec = docs.getFirst().get("spec");
    assertThat(spec.at("/parameters/port").asInt()).isEqualTo(8080);
    assertThat(Schemas.validate(type.getSpec().parameters.openAPIV3Schema, spec.get("parameters")))
        .isEmpty();
    JsonNode traitParams = spec.at("/traits/0/parameters");
    assertThat(traitParams.get("minReplicas").asInt()).isEqualTo(1);
    assertThat(Schemas.validate(autoscaler.parameters.openAPIV3Schema, traitParams)).isEmpty();
    assertThat(yaml).contains("# (integer, min 1, max 65535)", "#   replicas: 1");
    assertThat(docs.get(1).at("/metadata/namespace").asText()).isEqualTo("app-checkout");
  }

  @Test
  void refusesATraitTheTypeDoesNotAllow() throws IOException {
    ClusterComponentType type =
        fixture("fixtures/platform/component-types/web-service.yaml", ClusterComponentType.class);
    assertThatThrownBy(() ->
            Scaffold.component(
                "x", "y", "web-service", type.getSpec(), Map.of("other", new ClusterTraitSpec())))
        .hasMessage(
            "trait other is not allowed by component type web-service (allowed: autoscaler, set-replicas-annotation, alert-rules)");
  }

  @Test
  void requiredParametersWithoutDefaultGetAPlaceholderAndOptionalOnesAreCommentedOut()
      throws IOException {
    ClusterComponentType type =
        ComponentCommands.YAML.readValue(
            """
            spec:
              workloadType: deployment
              parameters:
                openAPIV3Schema:
                  type: object
                  required: [owner]
                  properties:
                    owner: {type: string, description: Who to call}
                    tier: {type: string, enum: [gold, silver]}
              resources: []
            """,
            ClusterComponentType.class);
    String yaml = Scaffold.component("x", "y", "t", type.getSpec(), Map.of());
    assertThat(yaml)
        .contains("    # Who to call (string, required)\n    owner: CHANGE-ME  # required\n");
    assertThat(yaml).contains("    # tier: CHANGE-ME\n");
  }
}
