package io.ssp.sdk;

import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Every module API request must carry the portal's signed user header (ADR-014); render hooks and
 * health checks are exempt (core and the kubelet call them, inside the hub's network policy). The
 * verified {@link Caller} is stored as the request property {@code ssp.caller}.
 */
@Provider
// Not @PreMatching: pre-matching filters run on the event loop, where the hub token check (a
// blocking TokenReview) cannot run. Every module serves /ssp/v1/caller (CallerResource) as a
// known route to check the filter on.
@Priority(Priorities.AUTHENTICATION)
public class ModuleApiFilter implements ContainerRequestFilter {
  public static final String CALLER = "ssp.caller";

  @ConfigProperty(name = "ssp.module.user-key-file", defaultValue = "/etc/ssp/portal-user-key/key")
  String keyFile;

  /**
   * Paths of this module that callers without a user reach (exact matches), for in-hub callers like
   * Alertmanager's webhook; the module's network policy limits who that can be.
   */
  @ConfigProperty(name = "ssp.module.unauthenticated-paths")
  java.util.Optional<java.util.List<String>> unauthenticated = java.util.Optional.empty();

  private volatile byte[] key;

  @Override
  public void filter(ContainerRequestContext ctx) {
    String path = ctx.getUriInfo().getPath();
    if (exempt(path) || declared(path, unauthenticated.orElse(java.util.List.of()))) {
      return;
    }
    Caller caller =
        SignedUser.verify(
            ctx.getHeaderString(SignedUser.HEADER), key(), System.currentTimeMillis() / 1000);
    String token = ctx.getHeaderString(TOKEN_HEADER);
    if ((caller == null || !caller.known()) && token != null && !token.isBlank()) {
      caller = tokenReview(token);
    }
    if (caller == null || !caller.known()) {
      ctx.abortWith(
          Response.status(Response.Status.UNAUTHORIZED)
              .entity(
                  "{\"error\":\"send the portal's signed X-SSP-User header, or your hub token in"
                      + " X-SSP-Token\"}")
              .build());
      return;
    }
    ctx.setProperty(CALLER, caller);
  }

  /**
   * Render hooks (core), admission and conversion webhooks (the API server), provider APIs (the
   * clusters module) and health checks are inside the hub's network policy and need no user.
   */
  static boolean exempt(String path) {
    String p = path.startsWith("/") ? path : "/" + path;
    return p.startsWith("/render/")
        || p.startsWith("/admission/")
        || p.equals("/convert")
        || p.startsWith("/q/")
        // The cluster-provider API that core and the clusters module call; not the rest of
        // /clusters/v1, which is the clusters module's user API.
        || p.equals("/clusters/v1/info")
        || p.equals("/clusters/v1/render")
        // The Git host contract (ADR-015) that core, modules and the portal call on a Git
        // provider module.
        || p.startsWith("/git/v1/");
  }

  static boolean declared(String path, java.util.List<String> paths) {
    String p = path.startsWith("/") ? path : "/" + path;
    return paths.contains(p);
  }

  /** CLI users send their hub bearer token (the API server's proxy drops Authorization). */
  public static final String TOKEN_HEADER = "X-SSP-Token";

  @jakarta.inject.Inject io.fabric8.kubernetes.client.KubernetesClient client;

  private Caller tokenReview(String token) {
    var review =
        client
            .resource(
                new io.fabric8.kubernetes.api.model.authentication.TokenReviewBuilder()
                    .withNewSpec()
                    .withToken(token)
                    .endSpec()
                    .build())
            .create();
    if (review.getStatus() == null || !Boolean.TRUE.equals(review.getStatus().getAuthenticated())) {
      return null;
    }
    var user = review.getStatus().getUser();
    return new Caller(
        user.getUsername(), user.getGroups() == null ? java.util.List.of() : user.getGroups());
  }

  /** The verified caller of the current request. */
  public static Caller caller(ContainerRequestContext ctx) {
    Object c = ctx.getProperty(CALLER);
    return c instanceof Caller caller ? caller : Caller.ANONYMOUS;
  }

  private byte[] key() {
    if (key == null) {
      try {
        key = Files.readAllBytes(Path.of(keyFile));
      } catch (java.io.IOException e) {
        return null;
      }
    }
    return key;
  }
}
