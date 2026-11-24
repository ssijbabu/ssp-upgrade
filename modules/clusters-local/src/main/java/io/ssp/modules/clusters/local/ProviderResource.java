package io.ssp.modules.clusters.local;

import io.ssp.modules.clusters.api.ProviderApi;
import io.ssp.modules.clusters.api.ProviderHandler;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/** The provider API for the local provider (ADR-013 contract 7). */
@Path("/clusters/v1")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class ProviderResource {
  private final ProviderHandler handler;

  public ProviderResource(LocalProvider provider) {
    this.handler = new ProviderHandler(provider);
  }

  @POST
  @Path("/info")
  public ProviderApi.Info info(ProviderApi.Request req) {
    return handler.info(req);
  }

  @POST
  @Path("/render")
  public ProviderApi.Rendered render(ProviderApi.Request req) {
    return handler.render(req);
  }
}
