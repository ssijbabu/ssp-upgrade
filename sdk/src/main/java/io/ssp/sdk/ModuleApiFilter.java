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
@Priority(Priorities.AUTHENTICATION)
public class ModuleApiFilter implements ContainerRequestFilter {
  public static final String CALLER = "ssp.caller";

  @ConfigProperty(name = "ssp.module.user-key-file", defaultValue = "/etc/ssp/portal-user-key/key")
  String keyFile;

  private volatile byte[] key;

  @Override
  public void filter(ContainerRequestContext ctx) {
    String path = ctx.getUriInfo().getPath();
    if (path.startsWith("/render/") || path.startsWith("/q/") || path.startsWith("/clusters/v1/")) {
      return;
    }
    Caller caller =
        SignedUser.verify(
            ctx.getHeaderString(SignedUser.HEADER), key(), System.currentTimeMillis() / 1000);
    if (caller == null || !caller.known()) {
      ctx.abortWith(
          Response.status(Response.Status.UNAUTHORIZED)
              .entity("{\"error\":\"a signed X-SSP-User header is required\"}")
              .build());
      return;
    }
    ctx.setProperty(CALLER, caller);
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
