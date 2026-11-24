package io.ssp.template;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.api.v1alpha1.WorkloadSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Large forEach inputs: a render either succeeds with exactly the expected objects or fails with a
 * {@link TemplateException} (budget or limit), never with another exception. Inputs are random with
 * a fixed seed, so a failure can be reproduced.
 */
class LargeInputPropertiesTest {

  static Stream<Arguments> endpointCases() {
    Random r = new Random(20261221L);
    return IntStream.range(0, 40).mapToObj(i -> Arguments.of(1 + r.nextInt(3000), r.nextInt(101)));
  }

  static Stream<Arguments> listSizes() {
    Random r = new Random(20261228L);
    return Stream.concat(
        Stream.of(0, 1, 9_999, 10_000, 10_001, 100_000).map(Arguments::of),
        IntStream.range(0, 24).mapToObj(i -> Arguments.of(r.nextInt(100_001))));
  }

  private final ComponentRenderer renderer = new ComponentRenderer();

  @ParameterizedTest(name = "{0} endpoints, {1}% external")
  @MethodSource("endpointCases")
  void endpointsFanOutToRoutesOrFailCleanly(int endpoints, int externalPercent) {
    WorkloadSpec w = ComponentRendererTest.workload();
    Map<String, WorkloadSpec.Endpoint> eps = new LinkedHashMap<>();
    int external = 0;
    for (int i = 0; i < endpoints; i++) {
      WorkloadSpec.Endpoint e = new WorkloadSpec.Endpoint();
      e.type = "HTTP";
      e.port = 1024 + i;
      boolean ext = (i * 100 / endpoints) < externalPercent;
      e.visibility = ext ? List.of("external") : new ArrayList<>();
      external += ext ? 1 : 0;
      eps.put("ep" + i, e);
    }
    w.endpoints = eps;
    var base = ComponentRendererTest.input(List.of(), null);
    var in =
        new ComponentRenderer.Input(
            base.application(),
            base.component(),
            base.environment(),
            base.typeName(),
            base.type(),
            base.traits(),
            base.parameters(),
            List.of(),
            w,
            base.gateway(),
            null,
            base.endpointTypes(),
            base.internalGateway());
    try {
      List<ObjectNode> out = renderer.render(in, Budget.defaults());
      assertThat(out.stream().filter(o -> o.path("kind").asText().equals("HTTPRoute")).count())
          .isEqualTo(external);
      assertThat(ComponentRendererTest.find(out, "Service").at("/spec/ports").size())
          .isEqualTo(endpoints);
    } catch (TemplateException expected) {
      assertThat(expected.getMessage()).containsAnyOf("budget", "limit", "timed out");
    }
  }

  @ParameterizedTest(name = "list of {0}")
  @MethodSource("listSizes")
  void bigListsInExpressionsFailCleanly(int n) {
    try {
      var out =
          new TemplateEngine()
              .render(
                  Yaml.read("a: ${lists.range(" + n + ").map(i, i % 7)}"),
                  Map.of(),
                  Budget.defaults());
      assertThat(out.get("a")).hasSize(n);
    } catch (TemplateException expected) {
      assertThat(expected.getMessage()).containsAnyOf("budget", "limit", "timed out");
    }
  }
}
