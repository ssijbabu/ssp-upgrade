package io.ssp.template;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * OpenChoreo's engine test cases (TestEngineRender), ported as YAML fixtures: SSP's engine on
 * cel-java renders the same output (ADR-007).
 */
class OpenChoreoCasesTest {

  static List<Arguments> cases() throws IOException {
    JsonNode all =
        Yaml.YAML.readTree(
            OpenChoreoCasesTest.class.getResourceAsStream("/openchoreo-engine-cases.yaml"));
    List<Arguments> out = new ArrayList<>();
    all.get("cases").forEach(c -> out.add(Arguments.of(c.get("name").asText(), c)));
    return out;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  void rendersLikeOpenChoreo(String name, JsonNode c) throws IOException {
    JsonNode template = Yaml.read(c.get("template").asText());
    JsonNode inputs = Yaml.YAML.readTree(c.get("inputs").asText());
    Map<String, JsonNode> vars = new TreeMap<>();
    if (inputs != null) {
      inputs.properties().forEach(e -> vars.put(e.getKey(), e.getValue()));
    }
    JsonNode got = new TemplateEngine().render(template, vars, Budget.defaults());
    assertThat(Yaml.canonical(got)).isEqualTo(Yaml.canonical(Yaml.read(c.get("want").asText())));
  }
}
