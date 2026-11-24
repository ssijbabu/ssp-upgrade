package io.ssp.modules.networking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.api.v1alpha1.WorkloadSpec;
import io.ssp.modules.networking.api.ClusterEndpointType;
import io.ssp.modules.networking.api.ClusterEndpointTypeSpec;
import io.ssp.modules.networking.api.EnvironmentGateway;
import io.ssp.sdk.Conditions;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.RenderHookServer;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import io.ssp.template.TemplateException;
import jakarta.ws.rs.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The networking module's render hooks (ADR-013 contract 6):
 *
 * <ul>
 *   <li>Freeze: the endpoint types the workload's endpoints use, frozen into the release.
 *   <li>PreRender: dependencies resolved in the binding's environment, their addresses as
 *       environment variables, and the gate {@code networking.ssp.io/DependenciesResolved}; the
 *       environment's gateways as inputs.
 *   <li>PostRender: the exposure objects of every endpoint, and the addresses for the status.
 * </ul>
 */
@Path("/render/v1")
public class NetworkingHooks extends RenderHookServer {

  private final KubernetesClient client;
  private final EndpointRenderer endpoints = new EndpointRenderer();

  public NetworkingHooks(KubernetesClient client) {
    this.client = client;
  }

  @Override
  protected Hooks.Response freeze(Hooks.Request request) {
    WorkloadSpec w =
        Serialization.jsonMapper().convertValue(request.workload.path("spec"), WorkloadSpec.class);
    Hooks.Response r = new Hooks.Response();
    if (w == null || w.endpoints == null || w.endpoints.isEmpty()) {
      return r;
    }
    TreeSet<String> used = new TreeSet<>();
    w.endpoints.values().forEach(ep -> used.add(EndpointRenderer.endpointTypeName(ep.type)));
    Sections.Release section = new Sections.Release();
    for (String name : used) {
      ClusterEndpointType t = client.resources(ClusterEndpointType.class).withName(name).get();
      if (t == null) {
        return failWith("EndpointTypeNotFound", "ClusterEndpointType " + name + " not found");
      }
      Sections.Frozen f = new Sections.Frozen();
      f.name = name;
      f.spec = Serialization.jsonMapper().valueToTree(t.getSpec());
      section.endpointTypes.add(f);
    }
    r.section = Extensions.tree(section);
    return r;
  }

  @Override
  protected Hooks.Response preRender(Hooks.Request request) {
    ComponentRelease release =
        Serialization.jsonMapper().convertValue(request.release, ComponentRelease.class);
    Sections.Workload section =
        release.getSpec().workload == null
            ? null
            : Extensions.get(
                release.getSpec().workload.extensions, Sections.MODULE, Sections.Workload.class);
    String environment = request.environment;
    List<Sections.Connection> connections =
        Dependencies.resolve(
            request.application,
            section == null ? List.of() : section.dependencies,
            (app, component) -> target(app, component, environment));
    Hooks.Response r = new Hooks.Response();
    for (Sections.Connection c : connections) {
      if ("Resolved".equals(c.state)) {
        r.env.put(c.envName, c.url);
      }
    }
    List<String> refused =
        connections.stream().filter(c -> "Refused".equals(c.state)).map(c -> c.message).toList();
    List<String> pending =
        connections.stream().filter(c -> "Pending".equals(c.state)).map(c -> c.message).toList();
    r.conditions.add(
        Conditions.of(
            Sections.GROUP,
            "Connected",
            refused.isEmpty() && pending.isEmpty(),
            !refused.isEmpty()
                ? "DependencyRefused"
                : !pending.isEmpty() ? "DependencyPending" : "Resolved",
            !refused.isEmpty()
                ? String.join("; ", refused)
                : !pending.isEmpty()
                    ? String.join("; ", pending)
                    : connections.size() + " dependencies resolved"));
    // The gate: a refused dependency holds Ready (as before modules); pending ones do not.
    r.conditions.add(
        Conditions.of(
            Sections.GROUP,
            "DependenciesResolved",
            refused.isEmpty(),
            refused.isEmpty() ? "Resolved" : "DependencyRefused",
            refused.isEmpty() ? "" : String.join("; ", refused)));
    ObjectNode inputs = Serialization.jsonMapper().createObjectNode();
    EnvironmentGateway.Spec gw = gateways(environment);
    if (gw != null) {
      inputs.set("gateway", Extensions.tree(gw.gateway));
      inputs.set("internalGateway", Extensions.tree(gw.internalGateway));
    }
    inputs.set("connections", Extensions.tree(connections));
    r.inputs = inputs;
    Sections.Status status = new Sections.Status();
    status.connections = connections;
    r.status = Extensions.tree(status);
    return r;
  }

  @Override
  protected Hooks.Response postRender(Hooks.Request request) {
    ComponentRelease release =
        Serialization.jsonMapper().convertValue(request.release, ComponentRelease.class);
    ReleaseBinding b =
        Serialization.jsonMapper().convertValue(request.binding, ReleaseBinding.class);
    Sections.Release frozen =
        Extensions.get(release.getSpec().extensions, Sections.MODULE, Sections.Release.class);
    JsonNode mine = request.inputs.get(Sections.MODULE);
    Sections.Status status = new Sections.Status();
    if (mine != null && mine.has("connections")) {
      status.connections =
          Serialization.jsonMapper()
              .convertValue(
                  mine.get("connections"),
                  Serialization.jsonMapper()
                      .getTypeFactory()
                      .constructCollectionType(List.class, Sections.Connection.class));
    }
    Hooks.Response r = new Hooks.Response();
    if (frozen == null || frozen.endpointTypes.isEmpty()) {
      r.status = Extensions.tree(status);
      return r;
    }
    Map<String, ClusterEndpointTypeSpec> types = new LinkedHashMap<>();
    for (Sections.Frozen f : frozen.endpointTypes) {
      types.put(
          f.name, Serialization.jsonMapper().convertValue(f.spec, ClusterEndpointTypeSpec.class));
    }
    String deployed =
        request.inputs.containsKey("core")
            ? request.inputs.get("core").path("deployedAs").asText(release.getSpec().component)
            : release.getSpec().component;
    ComponentRenderer.Input component =
        new ComponentRenderer.Input(
            request.application,
            deployed,
            request.environment,
            null,
            null,
            Map.of(),
            null,
            List.of(),
            release.getSpec().workload,
            b.getSpec().overrides);
    Sections.Gateway gateway = mine == null ? null : convert(mine.get("gateway"));
    Sections.Gateway internal = mine == null ? null : convert(mine.get("internalGateway"));
    EndpointRenderer.Input in = new EndpointRenderer.Input(component, types, gateway, internal);
    try {
      r.add = new ArrayList<>(endpoints.render(in, Budget.defaults()));
      status.endpoints = endpoints.addresses(in, Budget.defaults());
    } catch (TemplateException e) {
      return failWith("EndpointRenderFailed", e.getMessage());
    }
    r.status = Extensions.tree(status);
    return r;
  }

  private static Sections.Gateway convert(JsonNode n) {
    return n == null || n.isNull()
        ? null
        : Serialization.jsonMapper().convertValue(n, Sections.Gateway.class);
  }

  EnvironmentGateway.Spec gateways(String environment) {
    EnvironmentGateway g =
        io.ssp.sdk.Policies.forTarget(
            client,
            EnvironmentGateway.class,
            x ->
                x.getSpec() == null || x.getSpec().targetRef == null
                    ? null
                    : new io.ssp.sdk.Policies.TargetRef(
                        x.getSpec().targetRef.group,
                        x.getSpec().targetRef.kind,
                        x.getSpec().targetRef.name),
            "Environment",
            environment);
    return g == null ? null : g.getSpec();
  }

  /** The binding of a component in an environment, and the release it runs. */
  private Dependencies.Target target(String application, String component, String environment) {
    String ns = Constants.APPLICATION_NAMESPACE_PREFIX + application;
    for (ReleaseBinding t :
        client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems()) {
      if (environment.equals(t.getSpec().environment)
          && t.getStatus() != null
          && t.getStatus().release != null) {
        ComponentRelease r =
            client
                .resources(ComponentRelease.class)
                .inNamespace(ns)
                .withName(t.getStatus().release)
                .get();
        if (r != null && component.equals(r.getSpec().component)) {
          return new Dependencies.Target(t, r);
        }
      }
    }
    return null;
  }

  static ReleaseBindingSpec.Overrides none() {
    return null;
  }
}
