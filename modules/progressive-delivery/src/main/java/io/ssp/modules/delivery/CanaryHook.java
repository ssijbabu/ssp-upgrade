package io.ssp.modules.delivery;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.RenderHookServer;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import io.ssp.template.TemplateException;
import jakarta.ws.rs.Path;
import java.util.List;

/**
 * PostRender (ADR-013 contract 6), after networking: a binding with a canary renders the canary's
 * release under {@code <component>-canary} and gives it {@code canaryWeight} percent of the gateway
 * routes (plan week 18). Declares the route kinds, which networking rendered.
 */
@Path("/render/v1")
public class CanaryHook extends RenderHookServer {
  public static final String MODULE = "progressive-delivery";

  /** {@code ReleaseBinding.spec.extensions.progressive-delivery}. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Section {
    public Traffic traffic;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Traffic {
    public String canaryRelease;
    public Integer canaryWeight;
  }

  private final KubernetesClient client;
  private final ComponentRenderer renderer = new ComponentRenderer();

  public CanaryHook(KubernetesClient client) {
    this.client = client;
  }

  @Override
  protected Hooks.Response postRender(Hooks.Request request) {
    ReleaseBinding b =
        Serialization.jsonMapper().convertValue(request.binding, ReleaseBinding.class);
    Section s = Extensions.get(b.getSpec().extensions, MODULE, Section.class);
    if (s == null || s.traffic == null || s.traffic.canaryRelease == null) {
      return nothing();
    }
    ComponentRelease main =
        Serialization.jsonMapper().convertValue(request.release, ComponentRelease.class);
    String component = main.getSpec().component;
    ComponentRelease canary =
        client
            .resources(ComponentRelease.class)
            .inNamespace(b.getMetadata().getNamespace())
            .withName(s.traffic.canaryRelease)
            .get();
    if (canary == null || !component.equals(canary.getSpec().component)) {
      return failWith(
          "CanaryReleaseNotFound",
          "canary release " + s.traffic.canaryRelease + " of " + component + " not found");
    }
    int weight = s.traffic.canaryWeight == null ? 0 : s.traffic.canaryWeight;
    try {
      List<ObjectNode> canaryObjects =
          renderer.render(
              ComponentRenderer.renamed(
                  ComponentRenderer.inputOf(
                      canary, request.application, request.environment, b.getSpec().overrides),
                  Canary.name(component)),
              Budget.defaults());
      Hooks.Response r = new Hooks.Response();
      r.manifests = Canary.merge(request.manifests, canaryObjects, component, weight);
      ObjectNode status = Serialization.jsonMapper().createObjectNode();
      status.put("canaryRelease", s.traffic.canaryRelease);
      status.put("canaryWeight", weight);
      r.status = status;
      return r;
    } catch (TemplateException e) {
      return failWith("CanaryRenderFailed", e.getMessage());
    }
  }
}
