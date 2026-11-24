package io.ssp.modules.delivery;

import io.ssp.template.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class CanaryTest {

  static ObjectNode obj(String yaml) {
    return (ObjectNode) Yaml.read(yaml);
  }

  @Test
  void routesSplitTheTrafficAndTheCanaryRunsUnderItsOwnName() {
    var main =
        List.of(
            obj("{kind: Deployment, metadata: {name: web}}"),
            obj(
                "{kind: HTTPRoute, metadata: {name: web-site-ext}, spec: {rules: [{backendRefs: [{name: web, port: 8080}]}]}}"));
    var canary =
        List.of(
            obj("{kind: Deployment, metadata: {name: web-canary}}"),
            obj("{kind: HTTPRoute, metadata: {name: web-canary-site-ext}}"));
    List<ObjectNode> out = Canary.merge(main, canary, "web", 10);
    assertThat(out)
        .extracting(o -> o.at("/metadata/name").asText())
        .containsExactly("web", "web-site-ext", "web-canary");
    var refs = out.get(1).at("/spec/rules/0/backendRefs");
    assertThat(refs).hasSize(2);
    assertThat(refs.get(0).get("weight").asInt()).isEqualTo(90);
    assertThat(refs.get(1).get("name").asText()).isEqualTo("web-canary");
    assertThat(refs.get(1).get("weight").asInt()).isEqualTo(10);
    assertThat(main.get(1).at("/spec/rules/0/backendRefs")).as("input unchanged").hasSize(1);
  }

  @Test
  void theWeightIsAPercentage() {
    assertThatThrownBy(() -> Canary.merge(List.of(), List.of(), "web", 101))
        .hasMessageContaining("0 to 100");
  }
}
