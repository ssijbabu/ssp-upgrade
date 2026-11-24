package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.api.v1alpha1.ClusterComponentTypeSpec;
import io.ssp.api.v1alpha1.ClusterTraitSpec;
import io.ssp.api.v1alpha1.EnvironmentSpec;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.api.v1alpha1.SchemaSection;
import io.ssp.api.v1alpha1.TemplateValidation;
import io.ssp.api.v1alpha1.TraitInstance;
import io.ssp.api.v1alpha1.TraitPatch;
import io.ssp.api.v1alpha1.WorkloadSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders one component for one environment: its type's resources, then each trait (embedded traits
 * first, then the component's), each creating objects and patching what was rendered before it. The
 * result is the manifest bundle for one {@code ManifestWorkReplicaSet}.
 *
 * <p>Variables in templates: {@code metadata} (name, namespace, componentName, applicationName,
 * environmentName, labels, podSelectors, executor), {@code parameters}, {@code environmentConfigs},
 * {@code workload} (container, endpoints, dependencies), {@code gateway}, and in traits {@code
 * trait} (name, instanceName).
 */
public final class ComponentRenderer {

  /** Everything needed to render. */
  public record Input(
      String application,
      String component,
      String environment,
      String typeName,
      ClusterComponentTypeSpec type,
      Map<String, ClusterTraitSpec> traits,
      JsonNode parameters,
      List<TraitInstance> componentTraits,
      WorkloadSpec workload,
      EnvironmentSpec.Gateway gateway,
      ReleaseBindingSpec.Overrides overrides,
      Map<String, io.ssp.api.v1alpha1.ClusterEndpointTypeSpec> endpointTypes,
      EnvironmentSpec.Gateway internalGateway) {

    /** Without endpoint types (releases made before plan week 17): endpoints render nothing. */
    public Input(
        String application,
        String component,
        String environment,
        String typeName,
        ClusterComponentTypeSpec type,
        Map<String, ClusterTraitSpec> traits,
        JsonNode parameters,
        List<TraitInstance> componentTraits,
        WorkloadSpec workload,
        EnvironmentSpec.Gateway gateway,
        ReleaseBindingSpec.Overrides overrides) {
      this(
          application,
          component,
          environment,
          typeName,
          type,
          traits,
          parameters,
          componentTraits,
          workload,
          gateway,
          overrides,
          Map.of(),
          null);
    }
  }

  /** The same input for another component name (the canary of a release, plan week 18). */
  public static Input renamed(Input in, String component) {
    return new Input(
        in.application(),
        component,
        in.environment(),
        in.typeName(),
        in.type(),
        in.traits(),
        in.parameters(),
        in.componentTraits(),
        in.workload(),
        in.gateway(),
        in.overrides(),
        in.endpointTypes(),
        in.internalGateway());
  }

  /** An endpoint's address for one visibility. */
  public record Address(String name, String visibility, String type, String url) {}

  /** The endpoint type an endpoint of this protocol uses. */
  public static String endpointTypeName(String protocol) {
    return switch (protocol == null ? "HTTP" : protocol) {
      case "GRPC" -> "grpc";
      case "TCP" -> "tcp";
      case "UDP" -> "udp";
      default -> "http";
    };
  }

  private final TemplateEngine engine;
  private final ResourceRenderer resources;

  public ComponentRenderer(TemplateEngine engine) {
    this.engine = engine;
    this.resources = new ResourceRenderer(engine);
  }

  public ComponentRenderer() {
    this(new TemplateEngine());
  }

  public List<ObjectNode> render(Input in, Budget budget) {
    String typeLabel = "component type " + in.typeName();
    Map<String, JsonNode> vars = new LinkedHashMap<>();
    vars.put("metadata", metadata(in));
    vars.put(
        "parameters", checked(in.type().parameters, in.parameters(), typeLabel + " parameters"));
    vars.put(
        "environmentConfigs",
        checked(
            in.type().environmentConfigs,
            in.overrides() == null ? null : in.overrides().parameters,
            typeLabel + " environmentConfigs"));
    vars.put("workload", workload(in));
    vars.put(
        "gateway",
        Values.MAPPER.valueToTree(
            in.gateway() == null ? new EnvironmentSpec.Gateway() : in.gateway()));
    vars.put(
        "internalGateway",
        Values.MAPPER.valueToTree(
            in.internalGateway() == null ? new EnvironmentSpec.Gateway() : in.internalGateway()));

    validations(in.type().validations, vars, budget, typeLabel);
    List<ObjectNode> objects =
        new ArrayList<>(resources.render(in.type().resources, vars, budget, typeLabel));

    for (TraitUse use : traitUses(in)) {
      String label = "trait " + use.instance.instance() + " (" + use.instance.name + ")";
      ClusterTraitSpec trait = in.traits().get(use.instance.name);
      if (trait == null) {
        throw new TemplateException(label + ": ClusterTrait " + use.instance.name + " not found");
      }
      Map<String, JsonNode> tvars = new LinkedHashMap<>(vars);
      tvars.put(
          "parameters", checked(trait.parameters, use.instance.parameters, label + " parameters"));
      JsonNode envOverride =
          in.overrides() != null && in.overrides().traits != null
              ? in.overrides().traits.get(use.instance.instance())
              : null;
      tvars.put(
          "environmentConfigs",
          checked(
              trait.environmentConfigs,
              envOverride != null ? envOverride : use.instance.environmentConfigs,
              label + " environmentConfigs"));
      ObjectNode t = Values.JSON.objectNode();
      t.put("name", use.instance.name);
      t.put("instanceName", use.instance.instance());
      tvars.put("trait", t);

      validations(trait.validations, tvars, budget, label);
      List<ObjectNode> created = resources.render(trait.creates, tvars, budget, label);
      patch(objects, trait.patches, tvars, budget, label);
      objects.addAll(created);
    }
    objects.addAll(renderEndpoints(in, vars, budget));
    return objects;
  }

  /**
   * Each workload endpoint, for each of its visibilities (project when none), through its endpoint
   * type (plan week 17). Nothing when the release has no endpoint types.
   */
  private List<ObjectNode> renderEndpoints(Input in, Map<String, JsonNode> vars, Budget budget) {
    List<ObjectNode> out = new ArrayList<>();
    if (in.endpointTypes() == null || in.endpointTypes().isEmpty() || in.workload() == null) {
      return out;
    }
    for (var e : in.workload().endpoints.entrySet()) {
      for (EndpointUse use : uses(in, e.getKey(), e.getValue())) {
        String label = "endpoint " + e.getKey() + " (" + use.visibility() + ")";
        Map<String, JsonNode> evars = new LinkedHashMap<>(vars);
        evars.put("endpoint", endpointVar(e.getKey(), e.getValue(), use.visibility()));
        out.addAll(resources.render(use.templates().resources, evars, budget, label));
      }
    }
    return out;
  }

  /** The address of every endpoint with every visibility, for the binding's status. */
  public List<Address> addresses(Input in, Budget budget) {
    List<Address> out = new ArrayList<>();
    if (in.endpointTypes() == null || in.endpointTypes().isEmpty() || in.workload() == null) {
      return out;
    }
    Map<String, JsonNode> vars = new LinkedHashMap<>();
    vars.put("metadata", metadata(in));
    vars.put("workload", workload(in));
    vars.put(
        "gateway",
        Values.MAPPER.valueToTree(
            in.gateway() == null ? new EnvironmentSpec.Gateway() : in.gateway()));
    vars.put(
        "internalGateway",
        Values.MAPPER.valueToTree(
            in.internalGateway() == null ? new EnvironmentSpec.Gateway() : in.internalGateway()));
    for (var e : in.workload().endpoints.entrySet()) {
      for (EndpointUse use : uses(in, e.getKey(), e.getValue())) {
        if (use.templates().url == null) {
          continue;
        }
        Map<String, JsonNode> evars = new LinkedHashMap<>(vars);
        evars.put("endpoint", endpointVar(e.getKey(), e.getValue(), use.visibility()));
        JsonNode url = engine.render(Values.JSON.textNode(use.templates().url), evars, budget);
        out.add(new Address(e.getKey(), use.visibility(), e.getValue().type, url.asText()));
      }
    }
    return out;
  }

  private record EndpointUse(
      String visibility, io.ssp.api.v1alpha1.ClusterEndpointTypeSpec.Visibility templates) {}

  private List<EndpointUse> uses(Input in, String name, WorkloadSpec.Endpoint ep) {
    String typeName = endpointTypeName(ep.type);
    var type = in.endpointTypes().get(typeName);
    if (type == null) {
      throw new TemplateException(
          "endpoint " + name + ": ClusterEndpointType " + typeName + " is not in the release");
    }
    List<String> visibilities =
        ep.visibility == null || ep.visibility.isEmpty() ? List.of("project") : ep.visibility;
    List<EndpointUse> out = new ArrayList<>();
    for (String v : visibilities) {
      var templates = type.visibilities.get(v);
      if (templates == null) {
        throw new TemplateException(
            "endpoint " + name + ": ClusterEndpointType " + typeName + " has no visibility " + v);
      }
      out.add(new EndpointUse(v, templates));
    }
    return out;
  }

  private static ObjectNode endpointVar(String name, WorkloadSpec.Endpoint ep, String visibility) {
    ObjectNode n = Values.JSON.objectNode();
    n.put("name", name);
    n.put("type", ep.type);
    n.put("port", ep.port);
    n.put("basePath", ep.basePath == null ? "/" : ep.basePath);
    n.put("visibility", visibility);
    var callers = n.putArray("allowedCallers");
    if (ep.allowedCallers != null) {
      ep.allowedCallers.forEach(callers::add);
    }
    return n;
  }

  private record TraitUse(TraitInstance instance) {}

  private List<TraitUse> traitUses(Input in) {
    List<TraitUse> uses = new ArrayList<>();
    java.util.Set<String> seen = new java.util.HashSet<>();
    if (in.type().traits != null) {
      in.type().traits.forEach(t -> uses.add(new TraitUse(t)));
    }
    if (in.componentTraits() != null) {
      for (TraitInstance t : in.componentTraits()) {
        if (in.type().allowedTraits == null || !in.type().allowedTraits.contains(t.name)) {
          throw new TemplateException(
              "trait "
                  + t.name
                  + " is not allowed by component type "
                  + in.typeName()
                  + " (allowed: "
                  + (in.type().allowedTraits == null
                      ? "none"
                      : String.join(", ", in.type().allowedTraits))
                  + ")");
        }
        uses.add(new TraitUse(t));
      }
    }
    for (TraitUse u : uses) {
      if (!seen.add(u.instance.instance())) {
        throw new TemplateException(
            "two traits have the instance name "
                + u.instance.instance()
                + "; set instanceName on one of them");
      }
    }
    return uses;
  }

  private JsonNode checked(SchemaSection schema, JsonNode value, String label) {
    JsonNode s = schema == null ? null : schema.openAPIV3Schema;
    JsonNode filled = Schemas.withDefaults(s, value);
    List<String> errors = Schemas.validate(s, filled);
    if (!errors.isEmpty()) {
      throw new TemplateException(label + ": " + String.join("; ", errors));
    }
    return filled;
  }

  private void validations(
      List<TemplateValidation> rules, Map<String, JsonNode> vars, Budget budget, String label) {
    if (rules == null) {
      return;
    }
    for (TemplateValidation v : rules) {
      boolean ok;
      try {
        ok = engine.condition(v.rule, vars, budget);
      } catch (TemplateException e) {
        throw new TemplateException(
            label + ": validation " + TemplateException.fragment(v.rule) + ": " + e.getMessage(),
            e);
      }
      if (!ok) {
        throw new TemplateException(label + ": " + v.message);
      }
    }
  }

  private void patch(
      List<ObjectNode> objects,
      List<TraitPatch> patches,
      Map<String, JsonNode> vars,
      Budget budget,
      String label) {
    if (patches == null) {
      return;
    }
    for (TraitPatch p : patches) {
      String apiVersion =
          p.target.group == null || p.target.group.isBlank()
              ? p.target.version
              : p.target.group + "/" + p.target.version;
      for (ObjectNode obj : objects) {
        if (!apiVersion.equals(obj.path("apiVersion").asText())
            || !p.target.kind.equals(obj.path("kind").asText())) {
          continue;
        }
        Map<String, JsonNode> pvars = new LinkedHashMap<>(vars);
        pvars.put("resource", obj);
        if (p.target.where != null
            && !p.target.where.isBlank()
            && !engine.condition(p.target.where, pvars, budget)) {
          continue;
        }
        for (TraitPatch.Operation op : p.operations) {
          try {
            String path = engine.render(Values.JSON.textNode(op.path), pvars, budget).asText();
            JsonNode value = op.value == null ? null : engine.render(op.value, pvars, budget);
            JsonPatch.apply(obj, op.op, path, value);
          } catch (TemplateException e) {
            throw new TemplateException(
                label
                    + ": patch "
                    + op.op
                    + " "
                    + op.path
                    + " on "
                    + p.target.kind
                    + " "
                    + obj.path("metadata").path("name").asText()
                    + ": "
                    + e.getMessage(),
                e);
          }
        }
      }
    }
  }

  private static ObjectNode metadata(Input in) {
    ObjectNode m = Values.JSON.objectNode();
    m.put("name", in.component());
    m.put("namespace", in.application());
    m.put("componentName", in.component());
    m.put("applicationName", in.application());
    m.put("environmentName", in.environment());
    m.put("executor", "ssp-app-" + in.application());
    ObjectNode selectors = m.putObject("podSelectors");
    selectors.put("ssp.io/application", in.application());
    selectors.put("ssp.io/component", in.component());
    ObjectNode labels = m.putObject("labels");
    labels.put("ssp.io/application", in.application());
    labels.put("ssp.io/component", in.component());
    labels.put("ssp.io/environment", in.environment());
    labels.put("app.kubernetes.io/managed-by", "ssp");
    return m;
  }

  private static JsonNode workload(Input in) {
    WorkloadSpec w = in.workload() == null ? new WorkloadSpec() : in.workload();
    ObjectNode out = Values.MAPPER.valueToTree(w);
    // Binding env overrides replace workload env vars of the same name, or are appended.
    if (in.overrides() != null && in.overrides().env != null && !in.overrides().env.isEmpty()) {
      Map<String, String> env = new LinkedHashMap<>();
      if (w.container != null && w.container.env != null) {
        w.container.env.forEach(e -> env.put(e.name, e.value));
      }
      in.overrides().env.forEach(e -> env.put(e.name, e.value));
      ArrayNode a = Values.JSON.arrayNode();
      env.forEach((k, v) -> a.addObject().put("name", k).put("value", v == null ? "" : v));
      ((ObjectNode) out.withObject("/container")).set("env", a);
    }
    // Binding files are added, or replace workload files of the same name.
    if (in.overrides() != null && in.overrides().files != null && !in.overrides().files.isEmpty()) {
      Map<String, WorkloadSpec.File> files = new LinkedHashMap<>();
      if (w.container != null && w.container.files != null) {
        w.container.files.forEach(f -> files.put(f.name, f));
      }
      in.overrides().files.forEach(f -> files.put(f.name, f));
      ((ObjectNode) out.withObject("/container"))
          .set("files", Values.MAPPER.valueToTree(new ArrayList<>(files.values())));
    }
    if (!out.at("/container").has("files")) {
      ((ObjectNode) out.withObject("/container")).putArray("files");
    }
    if (!out.has("endpoints")) {
      out.putObject("endpoints");
    }
    if (!out.has("dependencies")) {
      out.putArray("dependencies");
    }
    return out;
  }
}
