package io.ssp.modules.networking;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.WorkloadSpec;
import io.ssp.modules.networking.api.ClusterEndpointType;
import io.ssp.modules.networking.api.ClusterEndpointTypeSpec;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Endpoint exposure (was part of core's renderer test): routes, network policies, addresses. */
class EndpointRendererTest {

  static ClusterEndpointTypeSpec http() throws Exception {
    return Serialization.unmarshal(
            Files.readString(Path.of("package/platform/endpoint-types/http.yaml")),
            ClusterEndpointType.class)
        .getSpec();
  }

  static WorkloadSpec workload() {
    return Serialization.unmarshal(
        """
        component: checkout-api
        container:
          image: nginxinc/nginx-unprivileged:1.29-alpine
        endpoints:
          http: {type: HTTP, port: 8080, visibility: [external]}
          metrics: {type: HTTP, port: 9090, visibility: []}
        """,
        WorkloadSpec.class);
  }

  static Sections.Gateway gateway(String name, String host) {
    Sections.Gateway g = new Sections.Gateway();
    g.name = name;
    g.namespace = "ssp-gateway";
    g.host = host;
    return g;
  }

  static EndpointRenderer.Input input(WorkloadSpec w) throws Exception {
    ComponentRenderer.Input component =
        new ComponentRenderer.Input(
            "checkout", "checkout-api", "dv", null, null, Map.of(), null, List.of(), w, null);
    return new EndpointRenderer.Input(
        component,
        Map.of("http", http()),
        gateway("ssp-gateway", "dv.ssp.local"),
        gateway("ssp-internal-gateway", "dv.internal.ssp.local"));
  }

  static ObjectNode find(List<ObjectNode> objects, String kind) {
    return objects.stream()
        .filter(o -> kind.equals(o.path("kind").asText()))
        .findFirst()
        .orElseThrow();
  }

  private final EndpointRenderer renderer = new EndpointRenderer();

  @Test
  void externalEndpointsGetARouteOnTheGateway() throws Exception {
    List<ObjectNode> out = renderer.render(input(workload()), Budget.defaults());
    assertThat(out)
        .extracting(o -> o.get("kind").asText())
        .containsExactly("NetworkPolicy", "HTTPRoute", "NetworkPolicy");
    JsonNode route = find(out, "HTTPRoute");
    assertThat(route.at("/metadata/name").asText()).isEqualTo("checkout-api-http-ext");
    assertThat(route.at("/spec/hostnames/0").asText())
        .isEqualTo("checkout-checkout-api.dv.ssp.local");
    assertThat(route.at("/spec/rules/0/backendRefs/0/port").asInt()).isEqualTo(8080);
  }

  @Test
  void endpointsGetANetworkPolicyPerVisibilityAndAnAddress() throws Exception {
    List<ObjectNode> out = renderer.render(input(workload()), Budget.defaults());
    List<ObjectNode> policies =
        out.stream().filter(o -> o.path("kind").asText().equals("NetworkPolicy")).toList();
    assertThat(policies)
        .extracting(p -> p.at("/metadata/name").asText())
        .containsExactly("checkout-api-http-external", "checkout-api-metrics-project");
    assertThat(renderer.addresses(input(workload()), Budget.defaults()))
        .extracting(a -> a.name + " " + a.visibility + " " + a.url)
        .containsExactly(
            "http external https://checkout-checkout-api.dv.ssp.local/",
            "metrics project http://checkout-api.checkout.svc.cluster.local:9090/");
  }

  @Test
  void internalEndpointsUseTheInternalGateway() throws Exception {
    WorkloadSpec w = workload();
    w.endpoints.get("http").visibility = List.of("internal");
    JsonNode route = find(renderer.render(input(w), Budget.defaults()), "HTTPRoute");
    assertThat(route.at("/spec/parentRefs/0/name").asText()).isEqualTo("ssp-internal-gateway");
    assertThat(route.at("/spec/hostnames/0").asText())
        .isEqualTo("checkout-checkout-api.dv.internal.ssp.local");
  }
}
