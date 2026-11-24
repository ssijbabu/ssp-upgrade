package io.ssp.modules.resources;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.modules.resources.api.Resource;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.RenderHookServer;
import jakarta.ws.rs.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PreRender (ADR-013 contract 6): resources the workload uses must be Ready in the binding's
 * environment first (plan week 20); their outputs become environment variables. The gate {@code
 * resources.ssp.io/ResourcesReady} reports it.
 */
@Path("/render/v1")
public class ResourcesHook extends RenderHookServer {
  public static final String MODULE = "resources";
  public static final String GROUP = "resources.ssp.io";

  /** {@code Workload.spec.extensions.resources} (was {@code Workload.spec.uses}). */
  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Section {
    public List<Use> uses = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Use {
    public String resource;
    public String envPrefix;
  }

  private final KubernetesClient client;

  public ResourcesHook(KubernetesClient client) {
    this.client = client;
  }

  @Override
  protected Hooks.Response preRender(Hooks.Request request) {
    ComponentRelease release =
        Serialization.jsonMapper().convertValue(request.release, ComponentRelease.class);
    Section section =
        release.getSpec().workload == null
            ? null
            : Extensions.get(release.getSpec().workload.extensions, MODULE, Section.class);
    if (section == null || section.uses.isEmpty()) {
      return nothing();
    }
    String ns = "app-" + request.application;
    Hooks.Response r = new Hooks.Response();
    List<String> waitingFor = new ArrayList<>();
    for (Use use : section.uses) {
      Resource res = resource(ns, use.resource, request.environment);
      if (res == null
          || res.getStatus() == null
          || !Conditions.isTrue(res.getStatus().conditions, Conditions.READY)) {
        waitingFor.add(
            use.resource + (res == null ? " (no Resource in " + request.environment + ")" : ""));
        continue;
      }
      String prefix =
          use.envPrefix != null
              ? use.envPrefix
              : use.resource.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_") + "_";
      res.getStatus()
          .outputs
          .forEach((k, v) ->
              r.env.put(prefix + k.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_"), v));
    }
    if (!waitingFor.isEmpty()) {
      Hooks.Response w =
          waitFor(
              "WaitingForResources",
              "waiting for resources to be ready in "
                  + request.environment
                  + ": "
                  + String.join(", ", waitingFor),
              20);
      w.conditions.add(
          io.ssp.sdk.Conditions.of(
              GROUP, "ResourcesReady", false, "Waiting", String.join(", ", waitingFor)));
      return w;
    }
    r.conditions.add(
        io.ssp.sdk.Conditions.of(
            GROUP, "ResourcesReady", true, "Ready", section.uses.size() + " resource(s) ready"));
    return r;
  }

  /** A Resource by name, or by {@code <name>-<environment>}, in the environment. */
  Resource resource(String ns, String name, String environment) {
    for (String n : List.of(name, name + "-" + environment)) {
      Resource r = client.resources(Resource.class).inNamespace(ns).withName(n).get();
      if (r != null && environment.equals(r.getSpec().environment)) {
        return r;
      }
    }
    return null;
  }
}
