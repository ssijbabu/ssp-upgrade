package io.ssp.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ClusterTrait;
import io.ssp.api.v1alpha1.ClusterTraitSpec;
import io.ssp.api.v1alpha1.EnvironmentSpec;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.api.v1alpha1.TraitInstance;
import io.ssp.api.v1alpha1.WorkloadSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The platform fixtures rendered for the checkout-api sample component. */
class ComponentRendererTest {

  static final ClusterComponentType WEB_SERVICE =
      Yaml.file("fixtures/platform/component-types/web-service.yaml", ClusterComponentType.class);
  static final Map<String, ClusterTraitSpec> TRAITS =
      Map.of(
          "autoscaler",
          Yaml.file("fixtures/platform/traits/autoscaler.yaml", ClusterTrait.class).getSpec(),
          "set-replicas-annotation",
          Yaml.file("fixtures/platform/traits/set-replicas-annotation.yaml", ClusterTrait.class)
              .getSpec());

  static final Map<String, io.ssp.modules.networking.api.ClusterEndpointTypeSpec> ENDPOINT_TYPES =
      Map.of(
          "http",
          Yaml.file(
                  "fixtures/platform/endpoint-types/http.yaml",
                  io.ssp.modules.networking.api.ClusterEndpointType.class)
              .getSpec());

  static WorkloadSpec workload() {
    return Yaml.YAML.convertValue(
        Yaml.read(
            """
            component: checkout-api
            container:
              image: nginxinc/nginx-unprivileged:1.29-alpine
              env: [{name: LOG_LEVEL, value: debug}, {name: KEEP, value: me}]
            endpoints:
              http: {type: HTTP, port: 8080, visibility: [external]}
              metrics: {type: HTTP, port: 9090, visibility: []}
            """),
        WorkloadSpec.class);
  }

  static EnvironmentSpec.Gateway gateway() {
    EnvironmentSpec.Gateway g = new EnvironmentSpec.Gateway();
    g.name = "ssp-gateway";
    g.namespace = "ssp-gateway";
    g.host = "dv.ssp.local";
    return g;
  }

  static ComponentRenderer.Input input(
      List<TraitInstance> traits, ReleaseBindingSpec.Overrides overrides) {
    return new ComponentRenderer.Input(
        "checkout",
        "checkout-api",
        "dv",
        "web-service",
        WEB_SERVICE.getSpec(),
        TRAITS,
        Yaml.read("port: 8080"),
        traits,
        workload(),
        gateway(),
        overrides,
        ENDPOINT_TYPES,
        internalGateway());
  }

  static EnvironmentSpec.Gateway internalGateway() {
    EnvironmentSpec.Gateway g = new EnvironmentSpec.Gateway();
    g.name = "ssp-internal-gateway";
    g.namespace = "ssp-gateway";
    g.host = "dv.internal.ssp.local";
    return g;
  }

  static TraitInstance trait(String name, String params) {
    return new TraitInstance(name, Yaml.read(params));
  }

  static ObjectNode find(List<ObjectNode> objects, String kind) {
    return objects.stream()
        .filter(o -> kind.equals(o.path("kind").asText()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + kind));
  }

  private final ComponentRenderer renderer = new ComponentRenderer();

  @Test
  void rendersTheWebServiceType() {
    List<ObjectNode> out = renderer.render(input(List.of(), null), Budget.defaults());
    assertThat(out)
        .extracting(o -> o.get("kind").asText())
        .containsExactly("Deployment", "Service", "NetworkPolicy", "HTTPRoute", "NetworkPolicy");

    JsonNode d = find(out, "Deployment");
    assertThat(d.at("/metadata/namespace").asText()).isEqualTo("checkout");
    assertThat(d.at("/spec/replicas").asInt()).isEqualTo(1);
    assertThat(d.at("/spec/selector/matchLabels/ssp.io~1component").asText())
        .isEqualTo("checkout-api");
    assertThat(d.at("/spec/template/spec/containers/0/ports")).hasSize(2);
    assertThat(d.at("/spec/template/spec/containers/0/resources/requests/cpu").asText())
        .isEqualTo("100m");
    assertThat(d.at("/spec/template/spec/containers/0").has("command")).as("omitted").isFalse();

    JsonNode route = find(out, "HTTPRoute");
    assertThat(route.at("/metadata/name").asText()).isEqualTo("checkout-api-http-ext");
    assertThat(route.at("/spec/hostnames/0").asText())
        .isEqualTo("checkout-checkout-api.dv.ssp.local");
    assertThat(route.at("/spec/rules/0/backendRefs/0/port").asInt()).isEqualTo(8080);
  }

  @Test
  void endpointsGetANetworkPolicyPerVisibilityAndAnAddress() {
    List<ObjectNode> out = renderer.render(input(List.of(), null), Budget.defaults());
    List<ObjectNode> policies =
        out.stream().filter(o -> o.path("kind").asText().equals("NetworkPolicy")).toList();
    assertThat(policies)
        .extracting(p -> p.at("/metadata/name").asText())
        .containsExactly("checkout-api-http-external", "checkout-api-metrics-project");
    // project: only pods of the same namespace; external: only the gateway's namespace.
    assertThat(policies.get(1).at("/spec/ingress/0/from/0/podSelector").isObject()).isTrue();
    assertThat(
            policies
                .get(0)
                .at(
                    "/spec/ingress/0/from/0/namespaceSelector/matchLabels/kubernetes.io~1metadata.name")
                .asText())
        .isEqualTo("ssp-gateway");
    assertThat(renderer.addresses(input(List.of(), null), Budget.defaults()))
        .containsExactly(
            new ComponentRenderer.Address(
                "http", "external", "HTTP", "https://checkout-checkout-api.dv.ssp.local/"),
            new ComponentRenderer.Address(
                "metrics",
                "project",
                "HTTP",
                "http://checkout-api.checkout.svc.cluster.local:9090/"));
  }

  @Test
  void internalEndpointsUseTheInternalGateway() {
    WorkloadSpec w = workload();
    w.endpoints.get("http").visibility = List.of("internal");
    var base = input(List.of(), null);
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
    JsonNode route = find(renderer.render(in, Budget.defaults()), "HTTPRoute");
    assertThat(route.at("/spec/parentRefs/0/name").asText()).isEqualTo("ssp-internal-gateway");
    assertThat(route.at("/spec/hostnames/0").asText())
        .isEqualTo("checkout-checkout-api.dv.internal.ssp.local");
  }

  @Test
  void theAutoscalerAddsAnHpaAndRemovesTheStaticReplicaCount() {
    List<ObjectNode> out =
        renderer.render(
            input(List.of(trait("autoscaler", "{minReplicas: 2, maxReplicas: 6}")), null),
            Budget.defaults());
    JsonNode hpa = find(out, "HorizontalPodAutoscaler");
    assertThat(hpa.at("/metadata/name").asText()).isEqualTo("checkout-api-autoscaler");
    assertThat(hpa.at("/spec/minReplicas").asInt()).isEqualTo(2);
    assertThat(hpa.at("/spec/maxReplicas").asInt()).isEqualTo(6);
    assertThat(hpa.at("/spec/metrics/0/resource/target/averageUtilization").asInt()).isEqualTo(80);
    assertThat(find(out, "Deployment").at("/spec").has("replicas")).isFalse();
  }

  @Test
  void bindingOverridesSetEnvironmentValuesTraitValuesAndEnv() {
    ReleaseBindingSpec.Overrides o = new ReleaseBindingSpec.Overrides();
    o.parameters = Yaml.read("{replicas: 3, resources: {cpu: 250m}}");
    o.traits = Map.of("autoscaler", Yaml.read("{enabled: false}"));
    o.env = List.of(new WorkloadSpec.EnvVar("LOG_LEVEL", "info"));
    List<ObjectNode> out =
        renderer.render(input(List.of(trait("autoscaler", "{}")), o), Budget.defaults());

    assertThat(out)
        .extracting(x -> x.get("kind").asText())
        .doesNotContain("HorizontalPodAutoscaler");
    JsonNode d = find(out, "Deployment");
    assertThat(d.at("/spec/replicas").asInt()).as("autoscaler disabled: no patch").isEqualTo(3);
    assertThat(d.at("/spec/template/spec/containers/0/resources/requests/cpu").asText())
        .isEqualTo("250m");
    assertThat(d.at("/spec/template/spec/containers/0/env").toString())
        .isEqualTo(
            "[{\"name\":\"LOG_LEVEL\",\"value\":\"info\"},{\"name\":\"KEEP\",\"value\":\"me\"}]");
  }

  @Test
  void aPatchTraitChangesTheDeployment() {
    List<ObjectNode> out =
        renderer.render(
            input(List.of(trait("set-replicas-annotation", "{note: hello}")), null),
            Budget.defaults());
    assertThat(find(out, "Deployment").at("/metadata/annotations/ssp.io~1note").asText())
        .isEqualTo("hello");
  }

  @Test
  void refusesTraitsTheTypeDoesNotAllow() {
    assertThatThrownBy(
            () -> renderer.render(input(List.of(trait("other", "{}")), null), Budget.defaults()))
        .isInstanceOf(TemplateException.class)
        .hasMessage(
            "trait other is not allowed by component type web-service (allowed: autoscaler, set-replicas-annotation, alert-rules)");
  }

  @Test
  void reportsParameterErrorsAndFailedValidations() {
    assertThatThrownBy(() ->
            renderer.render(
                input(List.of(trait("autoscaler", "{minReplicas: 0}")), null), Budget.defaults()))
        .hasMessage("trait autoscaler (autoscaler) parameters: minReplicas: must be at least 1");
    assertThatThrownBy(() ->
            renderer.render(
                input(List.of(trait("autoscaler", "{minReplicas: 5, maxReplicas: 2}")), null),
                Budget.defaults()))
        .hasMessage("trait autoscaler (autoscaler): maxReplicas must be at least minReplicas");

    WorkloadSpec noEndpoints = workload();
    noEndpoints.endpoints = Map.of();
    var in = input(List.of(), null);
    var bad =
        new ComponentRenderer.Input(
            in.application(),
            in.component(),
            in.environment(),
            in.typeName(),
            in.type(),
            in.traits(),
            in.parameters(),
            in.componentTraits(),
            noEndpoints,
            in.gateway(),
            in.overrides());
    assertThatThrownBy(() -> renderer.render(bad, Budget.defaults()))
        .hasMessage(
            "component type web-service: A web-service needs at least one endpoint. Use another type for workers.");
  }

  @Test
  void renderTimeForWebServiceWithAutoscaler() {
    var in = input(List.of(trait("autoscaler", "{}")), null);
    renderer.render(in, Budget.defaults()); // compile and cache expressions
    int runs = 200;
    long start = System.nanoTime();
    long cost = 0;
    for (int i = 0; i < runs; i++) {
      Budget b = Budget.defaults();
      renderer.render(in, b);
      cost = b.spent();
    }
    double ms = (System.nanoTime() - start) / 1e6 / runs;
    System.out.printf(
        "render web-service + autoscaler: %.2f ms per render, cost %d nodes%n", ms, cost);
    assertThat(ms).isLessThan(50);
  }

  @Test
  void bindingFilesAreMountedFromAConfigMapAndRestartThePodsWhenTheyChange() {
    ReleaseBindingSpec.Overrides o = new ReleaseBindingSpec.Overrides();
    WorkloadSpec.File f = new WorkloadSpec.File();
    f.name = "app.properties";
    f.mountPath = "/etc/app/app.properties";
    f.value = "feature=on";
    o.files = List.of(f);
    List<ObjectNode> out = renderer.render(input(List.of(), o), Budget.defaults());
    JsonNode cm = find(out, "ConfigMap");
    assertThat(cm.at("/metadata/name").asText()).isEqualTo("checkout-api-files");
    assertThat(cm.at("/data/app.properties").asText()).isEqualTo("feature=on");
    JsonNode pod = find(out, "Deployment").at("/spec/template");
    assertThat(pod.at("/spec/volumes/0/configMap/name").asText()).isEqualTo("checkout-api-files");
    assertThat(Yaml.canonical(pod.at("/spec/containers/0/volumeMounts/0")))
        .isEqualTo(
            Yaml.canonical(
                Yaml.read(
                    "{name: files, mountPath: /etc/app/app.properties, subPath: app.properties, readOnly: true}")));
    String hash = pod.at("/metadata/annotations/ssp.io~1files-hash").asText();

    f.value = "feature=off";
    String changed =
        find(renderer.render(input(List.of(), o), Budget.defaults()), "Deployment")
            .at("/spec/template/metadata/annotations/ssp.io~1files-hash")
            .asText();
    assertThat(changed).isNotEqualTo(hash);

    // Without files: no ConfigMap and no volumes.
    List<ObjectNode> none = renderer.render(input(List.of(), null), Budget.defaults());
    assertThat(none).extracting(x -> x.get("kind").asText()).doesNotContain("ConfigMap");
    assertThat(find(none, "Deployment").at("/spec/template/spec").has("volumes")).isFalse();
  }
}
