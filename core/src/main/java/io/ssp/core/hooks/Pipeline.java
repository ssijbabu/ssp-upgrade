package io.ssp.core.hooks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.modules.RenderHook;
import io.ssp.api.modules.RenderHookSpec;
import io.ssp.api.v1alpha1.Constants;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runs the render hooks of one phase in order and merges their answers (ADR-013 contract 6). The
 * first {@code fail} or {@code wait} stops the phase. Hooks may change what core renders only as
 * the contract allows: in PostRender a hook adds objects, and removes or replaces only objects of
 * the kinds it declared or objects a hook of its module added.
 */
@ApplicationScoped
public class Pipeline {

  /** What a phase produced. */
  public static class Result {
    public Hooks.Outcome wait;
    public Hooks.Outcome fail;
    public String waitingModule;
    public final Map<String, JsonNode> sections = new LinkedHashMap<>();
    public final Map<String, String> env = new LinkedHashMap<>();
    public String image;
    public String rename;
    public final Map<String, JsonNode> inputs = new LinkedHashMap<>();
    public final Map<String, JsonNode> status = new LinkedHashMap<>();
    public final List<Hooks.Condition> conditions = new ArrayList<>();
    public List<ObjectNode> manifests;
    public String pendingRelease;
    public boolean readOnly;
    public final Set<String> called = new HashSet<>();

    public boolean stopped() {
      return wait != null || fail != null;
    }
  }

  private final HookRegistry registry;
  private final HookClient client;

  public Pipeline(HookRegistry registry, HookClient client) {
    this.registry = registry;
    this.client = client;
  }

  /** Variables for {@code when}: the request's objects. */
  public static Map<String, JsonNode> vars(Hooks.Request r) {
    Map<String, JsonNode> v = new LinkedHashMap<>();
    ObjectNode empty = Serialization.jsonMapper().createObjectNode();
    v.put("binding", r.binding == null ? empty : r.binding);
    v.put("release", r.release == null ? empty : r.release);
    v.put("component", r.component == null ? empty : r.component);
    v.put("workload", r.workload == null ? empty : r.workload);
    v.put("environment", r.environmentObject == null ? empty : r.environmentObject);
    return v;
  }

  public Result run(String phase, Hooks.Request request) {
    Result out = new Result();
    // What earlier phases gave (PreRender's inputs reach PostRender hooks: the gateway for
    // endpoints, connections, the line's name); hooks of this phase add to it.
    if (request.inputs != null) {
      out.inputs.putAll(request.inputs);
    }
    request.phase = phase;
    if (RenderHookSpec.POST_RENDER.equals(phase)) {
      out.manifests = new ArrayList<>(request.manifests);
    }
    Map<String, JsonNode> vars = vars(request);
    for (RenderHook hook : registry.forPhase(phase)) {
      if (!When.holds(hook.getSpec().when, vars)) {
        continue;
      }
      String module = hook.getSpec().module;
      if (out.manifests != null) {
        request.manifests = out.manifests;
      }
      request.inputs = out.inputs;
      Hooks.Response r = client.call(hook, request);
      out.called.add(module);
      if (r.fail != null) {
        out.fail = r.fail;
        out.waitingModule = module;
        return out;
      }
      if (r.wait != null) {
        out.wait = r.wait;
        out.waitingModule = module;
        if (r.status != null) {
          out.status.put(module, r.status);
        }
        out.conditions.addAll(owned(module, r.conditions));
        if (r.pendingRelease != null) {
          out.pendingRelease = r.pendingRelease;
        }
        return out;
      }
      if (r.section != null) {
        out.sections.put(module, r.section);
      }
      out.env.putAll(r.env);
      if (r.image != null) {
        out.image = r.image;
      }
      if (r.rename != null) {
        out.rename = r.rename;
      }
      if (r.inputs != null) {
        out.inputs.put(module, r.inputs);
      }
      if (r.status != null) {
        out.status.put(module, r.status);
      }
      out.conditions.addAll(owned(module, r.conditions));
      if (Boolean.TRUE.equals(r.readOnly)) {
        out.readOnly = true;
      }
      if (out.manifests != null) {
        String problem = mergeManifests(hook, out.manifests, r);
        if (problem != null) {
          out.fail = new Hooks.Outcome("HookBrokeContract", problem, 60);
          out.waitingModule = module;
          return out;
        }
      }
    }
    return out;
  }

  /**
   * Conditions whose type is not prefixed with a group are prefixed with the module's name, so a
   * module can never set core's conditions (Ready, Rendered, ...).
   */
  static List<Hooks.Condition> owned(String module, List<Hooks.Condition> conditions) {
    List<Hooks.Condition> out = new ArrayList<>();
    for (Hooks.Condition c : conditions) {
      if (c.type == null) {
        continue;
      }
      if (!c.type.contains("/")) {
        c.type = module + ".ssp.io/" + c.type;
      }
      out.add(c);
    }
    return out;
  }

  /**
   * Equal as JSON: a hook's answer is parsed from JSON (ints) while core's render is in memory
   * (longs, decimals), and ObjectNode.equals tells those apart.
   */
  static boolean sameJson(ObjectNode a, ObjectNode b) {
    try {
      var mapper = io.fabric8.kubernetes.client.utils.Serialization.jsonMapper();
      return mapper
          .readTree(mapper.writeValueAsString(a))
          .equals(mapper.readTree(mapper.writeValueAsString(b)));
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      return false;
    }
  }

  /** Applies a PostRender answer to the manifests, or says why it breaks the contract. */
  static String mergeManifests(RenderHook hook, List<ObjectNode> manifests, Hooks.Response r) {
    String module = hook.getSpec().module;
    if (r.manifests != null) {
      Set<String> before = keys(manifests);
      Set<String> after = keys(r.manifests);
      for (ObjectNode m : manifests) {
        String k = key(m);
        boolean mayChange =
            hook.getSpec().kinds.contains("*")
                || hook.getSpec().kinds.contains(kind(m))
                || module.equals(
                    m.path("metadata")
                        .path("annotations")
                        .path(Constants.ANNOTATION_RENDERED_BY)
                        .asText());
        if (!mayChange) {
          if (!after.contains(k)) {
            return "module " + module + " removed " + k + ", which it may not change";
          }
          ObjectNode replaced = byKey(r.manifests, k);
          if (replaced != null && !sameJson(replaced, m)) {
            return "module " + module + " changed " + k + ", which it may not change";
          }
        }
      }
      List<ObjectNode> next = new ArrayList<>();
      for (ObjectNode m : r.manifests) {
        if (!before.contains(key(m))) {
          mark(m, module);
        }
        next.add(m);
      }
      manifests.clear();
      manifests.addAll(next);
    }
    for (ObjectNode m : r.add) {
      mark(m, module);
      manifests.add(m);
    }
    return null;
  }

  private static void mark(ObjectNode m, String module) {
    m.withObject("/metadata")
        .withObject("/annotations")
        .put(Constants.ANNOTATION_RENDERED_BY, module);
  }

  private static ObjectNode byKey(List<ObjectNode> list, String key) {
    return list.stream().filter(m -> key(m).equals(key)).findFirst().orElse(null);
  }

  private static Set<String> keys(List<ObjectNode> list) {
    Set<String> s = new HashSet<>();
    list.forEach(m -> s.add(key(m)));
    return s;
  }

  static String kind(ObjectNode m) {
    return m.path("apiVersion").asText() + "/" + m.path("kind").asText();
  }

  static String key(ObjectNode m) {
    return kind(m)
        + "/"
        + m.path("metadata").path("namespace").asText("")
        + "/"
        + m.path("metadata").path("name").asText();
  }
}
