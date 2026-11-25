package io.ssp.core.hooks;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.modules.RenderHook;
import io.ssp.api.modules.RenderHookSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class PipelineTest {

  static RenderHook hook(String module, String phase, int order, String when, String... kinds) {
    RenderHook h = new RenderHook();
    h.setMetadata(
        new ObjectMetaBuilder().withName(module + "." + phase).withResourceVersion("1").build());
    RenderHookSpec s = new RenderHookSpec();
    s.module = module;
    s.phase = phase;
    s.order = order;
    s.when = when;
    s.kinds = List.of(kinds);
    s.service = new RenderHookSpec.Service();
    h.setSpec(s);
    return h;
  }

  static ObjectNode obj(String apiVersion, String kind, String name) {
    ObjectNode o = Serialization.jsonMapper().createObjectNode();
    o.put("apiVersion", apiVersion).put("kind", kind);
    o.putObject("metadata").put("name", name);
    return o;
  }

  /** A pipeline whose hooks answer from a map instead of over HTTP. */
  static Pipeline pipeline(
      List<RenderHook> hooks, Map<String, Function<Hooks.Request, Hooks.Response>> answers) {
    HookRegistry registry = new HookRegistry(null);
    registry.set(hooks);
    HookClient client =
        new HookClient() {
          @Override
          public Hooks.Response call(RenderHook hook, Hooks.Request request) {
            return answers.get(hook.getSpec().module).apply(request);
          }
        };
    return new Pipeline(registry, client);
  }

  @Test
  void preRenderHooksRunInOrderAndTheFirstWaitStops() {
    List<String> called = new ArrayList<>();
    var p =
        pipeline(
            List.of(
                hook("b", "PreRender", 20, null),
                hook("a", "PreRender", 10, null),
                hook("c", "PreRender", 30, null)),
            Map.of(
                "a",
                    r -> {
                      called.add("a");
                      Hooks.Response x = new Hooks.Response();
                      x.env.put("A", "1");
                      return x;
                    },
                "b",
                    r -> {
                      called.add("b");
                      Hooks.Response x = new Hooks.Response();
                      x.wait = new Hooks.Outcome("Waiting", "db", 5);
                      return x;
                    },
                "c",
                    r -> {
                      called.add("c");
                      return new Hooks.Response();
                    }));
    var out = p.run("PreRender", new Hooks.Request());
    assertThat(called).containsExactly("a", "b");
    assertThat(out.env).containsEntry("A", "1");
    assertThat(out.wait.reason).isEqualTo("Waiting");
    assertThat(out.waitingModule).isEqualTo("b");
  }

  @Test
  void whenSelectsTheBindingsAHookIsCalledFor() {
    var p =
        pipeline(
            List.of(hook("lines", "PreRender", 1, "binding.spec.environment == 'pr'")),
            Map.of(
                "lines",
                r -> {
                  Hooks.Response x = new Hooks.Response();
                  x.rename = "api-v2";
                  return x;
                }));
    Hooks.Request dv = new Hooks.Request();
    dv.binding = Serialization.unmarshal("{\"spec\":{\"environment\":\"dv\"}}", ObjectNode.class);
    assertThat(p.run("PreRender", dv).rename).isNull();
    Hooks.Request pr = new Hooks.Request();
    pr.binding = Serialization.unmarshal("{\"spec\":{\"environment\":\"pr\"}}", ObjectNode.class);
    assertThat(p.run("PreRender", pr).rename).isEqualTo("api-v2");
  }

  @Test
  void postRenderAddsObjectsAndMarksWhoAddedThem() {
    var p =
        pipeline(
            List.of(hook("networking", "PostRender", 100, null)),
            Map.of(
                "networking",
                r -> {
                  Hooks.Response x = new Hooks.Response();
                  x.add.add(obj("gateway.networking.k8s.io/v1", "HTTPRoute", "api"));
                  return x;
                }));
    Hooks.Request req = new Hooks.Request();
    req.manifests = new ArrayList<>(List.of(obj("apps/v1", "Deployment", "api")));
    var out = p.run("PostRender", req);
    assertThat(out.manifests).hasSize(2);
    assertThat(out.manifests.get(1).at("/metadata/annotations/ssp.io~1rendered-by").asText())
        .isEqualTo("networking");
  }

  @Test
  void postRenderHooksSeeWhatPreRenderHooksGave() {
    // networking's PreRender gives the environment's gateway; its PostRender renders routes with
    // it.
    var p =
        pipeline(
            List.of(
                hook("networking", "PreRender", 30, null),
                hook("networking", "PostRender", 100, null)),
            Map.of(
                "networking",
                r -> {
                  Hooks.Response x = new Hooks.Response();
                  if ("PreRender".equals(r.phase)) {
                    x.inputs =
                        Serialization.unmarshal(
                            "{\"gateway\":{\"namespace\":\"ssp-gateway\"}}", ObjectNode.class);
                  } else {
                    x.add.add(
                        obj(
                            "gateway.networking.k8s.io/v1",
                            "HTTPRoute",
                            r.inputs.get("networking").at("/gateway/namespace").asText("missing")));
                  }
                  return x;
                }));
    Hooks.Request req = new Hooks.Request();
    var pre = p.run("PreRender", req);
    req.manifests = new ArrayList<>();
    req.inputs = pre.inputs;
    var post = p.run("PostRender", req);
    assertThat(post.manifests.getFirst().at("/metadata/name").asText()).isEqualTo("ssp-gateway");
    assertThat(post.inputs).containsKey("networking");
  }

  @Test
  void anObjectPassedBackUnchangedOverJsonIsNotAChange() {
    // Core renders in memory (here a long); the hook's answer is parsed from JSON (an int): the
    // same
    // Deployment must not count as changed (progressive-delivery returns the whole list).
    ObjectNode rendered = obj("apps/v1", "Deployment", "web");
    rendered.putObject("spec").put("replicas", 2L);
    ObjectNode parsed =
        Serialization.unmarshal(
            "{\"apiVersion\":\"apps/v1\",\"kind\":\"Deployment\",\"metadata\":{\"name\":\"web\"},"
                + "\"spec\":{\"replicas\":2}}",
            ObjectNode.class);
    var p =
        pipeline(
            List.of(
                hook(
                    "progressive-delivery",
                    "PostRender",
                    200,
                    null,
                    "gateway.networking.k8s.io/v1/HTTPRoute")),
            Map.of(
                "progressive-delivery",
                r -> {
                  Hooks.Response x = new Hooks.Response();
                  x.manifests = new ArrayList<>(List.of(parsed));
                  return x;
                }));
    Hooks.Request req = new Hooks.Request();
    req.manifests = new ArrayList<>(List.of(rendered));
    assertThat(p.run("PostRender", req).fail).isNull();
    // A real change is still refused.
    ObjectNode scaled = parsed.deepCopy();
    ((ObjectNode) scaled.get("spec")).put("replicas", 5);
    var q =
        pipeline(
            List.of(
                hook(
                    "progressive-delivery",
                    "PostRender",
                    200,
                    null,
                    "gateway.networking.k8s.io/v1/HTTPRoute")),
            Map.of(
                "progressive-delivery",
                r -> {
                  Hooks.Response x = new Hooks.Response();
                  x.manifests = new ArrayList<>(List.of(scaled));
                  return x;
                }));
    Hooks.Request req2 = new Hooks.Request();
    req2.manifests = new ArrayList<>(List.of(rendered));
    assertThat(q.run("PostRender", req2).fail.message).contains("changed apps/v1/Deployment");
  }

  @Test
  void aHookMayChangeOnlyTheKindsItDeclaredOrWhatItsModuleAdded() {
    ObjectNode deployment = obj("apps/v1", "Deployment", "api");
    var removesDeployment =
        pipeline(
            List.of(
                hook("alerts", "PostRender", 1, null, "monitoring.coreos.com/v1/PrometheusRule")),
            Map.of(
                "alerts",
                r -> {
                  Hooks.Response x = new Hooks.Response();
                  x.manifests = new ArrayList<>();
                  return x;
                }));
    Hooks.Request req = new Hooks.Request();
    req.manifests = new ArrayList<>(List.of(deployment));
    var out = removesDeployment.run("PostRender", req);
    assertThat(out.fail).isNotNull();
    assertThat(out.fail.reason).isEqualTo("HookBrokeContract");
    assertThat(out.fail.message).contains("alerts removed apps/v1/Deployment");

    var removesRules =
        pipeline(
            List.of(
                hook("alerts", "PostRender", 1, null, "monitoring.coreos.com/v1/PrometheusRule")),
            Map.of(
                "alerts",
                r -> {
                  Hooks.Response x = new Hooks.Response();
                  x.manifests = new ArrayList<>(List.of(deployment));
                  return x;
                }));
    Hooks.Request req2 = new Hooks.Request();
    req2.manifests =
        new ArrayList<>(
            List.of(deployment, obj("monitoring.coreos.com/v1", "PrometheusRule", "r")));
    var ok = removesRules.run("PostRender", req2);
    assertThat(ok.fail).isNull();
    assertThat(ok.manifests).hasSize(1);
  }

  @Test
  void conditionsWithoutAGroupAreScopedToTheModule() {
    var owned =
        Pipeline.owned(
            "networking",
            List.of(
                new Hooks.Condition("Ready", "True", "x", ""),
                new Hooks.Condition("networking.ssp.io/Connected", "True", "x", "")));
    assertThat(owned)
        .extracting(c -> c.type)
        .containsExactly("networking.ssp.io/Ready", "networking.ssp.io/Connected");
  }
}
