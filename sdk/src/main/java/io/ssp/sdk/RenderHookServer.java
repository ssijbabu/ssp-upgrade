package io.ssp.sdk;

import io.ssp.api.modules.Hooks;
import io.ssp.api.modules.RenderHookSpec;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/**
 * Base of a module's render hook (ADR-013 contract 6). Subclasses add {@code @Path("/render/v1")}
 * and override the phases they registered. Every method may answer {@link #nothing()}.
 */
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public abstract class RenderHookServer {

  @POST
  public Hooks.Response handle(@QueryParam("phase") String phase, Hooks.Request request) {
    String p = phase != null ? phase : request.phase;
    return switch (p == null ? "" : p) {
      case RenderHookSpec.FREEZE -> freeze(request);
      case RenderHookSpec.PRE_RENDER -> preRender(request);
      case RenderHookSpec.POST_RENDER -> postRender(request);
      default -> {
        Hooks.Response r = new Hooks.Response();
        r.fail = new Hooks.Outcome("UnknownPhase", "unknown hook phase " + p, null);
        yield r;
      }
    };
  }

  /** While core freezes a release: the module's section to store in the release. */
  protected Hooks.Response freeze(Hooks.Request request) {
    return nothing();
  }

  /** Before core renders a binding: wait, fail, add env, replace the image, rename, give inputs. */
  protected Hooks.Response preRender(Hooks.Request request) {
    return nothing();
  }

  /** After core rendered: add objects, or rewrite those of the kinds the hook declared. */
  protected Hooks.Response postRender(Hooks.Request request) {
    return nothing();
  }

  public static Hooks.Response nothing() {
    return new Hooks.Response();
  }

  public static Hooks.Response waitFor(String reason, String message, int recheckSeconds) {
    Hooks.Response r = new Hooks.Response();
    r.wait = new Hooks.Outcome(reason, message, recheckSeconds);
    return r;
  }

  public static Hooks.Response failWith(String reason, String message) {
    Hooks.Response r = new Hooks.Response();
    r.fail = new Hooks.Outcome(reason, message, null);
    return r;
  }
}
