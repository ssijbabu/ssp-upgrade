package io.ssp.modules.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class CanaryTest {

  static final com.fasterxml.jackson.databind.ObjectMapper YAML =
      new com.fasterxml.jackson.databind.ObjectMapper(
          new com.fasterxml.jackson.dataformat.yaml.YAMLFactory());

  static ObjectNode obj(String yaml) {
    try {
      return (ObjectNode) YAML.readTree(yaml);
    } catch (java.io.IOException e) {
      throw new IllegalArgumentException(e);
    }
  }

  @Test
  void theCanaryIsReachableWhereTheComponentIs() {
    // Application namespaces deny by default; the gateway's policy selects the component's pods.
    var main =
        List.of(
            obj("{kind: Deployment, metadata: {name: web}}"),
            obj(
                "{kind: NetworkPolicy, metadata: {name: web-site-external}, spec: {podSelector:"
                    + " {matchLabels: {ssp.io/component: web, ssp.io/application: shop}}}}"),
            obj(
                "{kind: NetworkPolicy, metadata: {name: other-policy}, spec: {podSelector:"
                    + " {matchLabels: {ssp.io/component: api}}}}"));
    var canary = List.of(obj("{kind: Deployment, metadata: {name: web-canary}}"));
    List<ObjectNode> out = Canary.merge(main, canary, "web", 10);
    assertThat(out)
        .extracting(o -> o.at("/metadata/name").asText())
        .containsExactly(
            "web", "web-site-external", "other-policy", "web-canary", "web-canary-site-external");
    ObjectNode copy = out.get(4);
    assertThat(copy.at("/spec/podSelector/matchLabels/ssp.io~1component").asText())
        .isEqualTo("web-canary");
    assertThat(copy.at("/spec/podSelector/matchLabels/ssp.io~1application").asText())
        .isEqualTo("shop");
    // The main policy is unchanged.
    assertThat(out.get(1).at("/spec/podSelector/matchLabels/ssp.io~1component").asText())
        .isEqualTo("web");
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
