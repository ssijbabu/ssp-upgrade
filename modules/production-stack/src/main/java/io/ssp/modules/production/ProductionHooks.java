package io.ssp.modules.production;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.RenderHookServer;
import jakarta.ws.rs.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Release lines and adoption (plan week 21) as render hooks (ADR-013 contract 6):
 *
 * <ul>
 *   <li>PreRender: a binding with a line runs its component as {@code <component>-<line>}.
 *   <li>PostRender: an adopting binding delivers only the workload objects, in the namespace that
 *       already runs them, read-only.
 * </ul>
 */
@Path("/render/v1")
public class ProductionHooks extends RenderHookServer {
  public static final String MODULE = "production-stack";

  /** {@code ReleaseBinding.spec.extensions.production-stack}. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Section {
    public String line;
    public Adopt adopt;
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Adopt {
    public String namespace;
  }

  static Section section(Hooks.Request request) {
    ReleaseBinding b =
        Serialization.jsonMapper().convertValue(request.binding, ReleaseBinding.class);
    return Extensions.get(b.getSpec().extensions, MODULE, Section.class);
  }

  @Override
  protected Hooks.Response preRender(Hooks.Request request) {
    Section s = section(request);
    if (s == null || s.line == null) {
      return nothing();
    }
    Hooks.Response r = new Hooks.Response();
    r.rename = request.release.path("spec").path("component").asText() + "-" + s.line;
    return r;
  }

  @Override
  protected Hooks.Response postRender(Hooks.Request request) {
    Section s = section(request);
    if (s == null || s.adopt == null) {
      return nothing();
    }
    Hooks.Response r = new Hooks.Response();
    r.manifests = adopted(request.manifests, s.adopt.namespace);
    r.readOnly = true;
    return r;
  }

  /** Only the workload objects, in the namespace that already runs them. */
  static List<ObjectNode> adopted(List<ObjectNode> manifests, String namespace) {
    List<ObjectNode> out = new ArrayList<>();
    for (ObjectNode m : manifests) {
      String kind = m.path("kind").asText();
      if (kind.equals("Deployment") || kind.equals("StatefulSet")) {
        ObjectNode copy = m.deepCopy();
        copy.withObject("/metadata").put("namespace", namespace);
        out.add(copy);
      }
    }
    return out;
  }
}
