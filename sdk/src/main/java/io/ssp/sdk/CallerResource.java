package io.ssp.sdk;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.util.Map;

/**
 * Who this module takes the caller to be (every module serves it): the portal and the CLI can check
 * their identity reaches the module, and the conformance suite checks that a request without a user
 * is refused on a route the module certainly has.
 */
@Path("/ssp/v1/caller")
@Produces(MediaType.APPLICATION_JSON)
public class CallerResource {
  @Context ContainerRequestContext request;

  @GET
  public Map<String, Object> caller() {
    Caller c = ModuleApiFilter.caller(request);
    return Map.of("user", c.user(), "groups", c.groups());
  }
}
