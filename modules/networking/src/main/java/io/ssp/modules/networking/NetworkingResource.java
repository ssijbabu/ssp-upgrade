package io.ssp.modules.networking;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.Access;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.ModuleApiFilter;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.List;

/** The networking module API (ADR-013 contract 9): addresses and dependencies per environment. */
@Path("/networking/v1/applications/{application}")
@Produces(MediaType.APPLICATION_JSON)
public class NetworkingResource {
  private final KubernetesClient client;

  @Context ContainerRequestContext request;

  public NetworkingResource(KubernetesClient client) {
    this.client = client;
  }

  public record Row(
      String component,
      String environment,
      String binding,
      List<Sections.Address> endpoints,
      List<Sections.Connection> connections) {}

  @GET
  @Path("/components/{component}/endpoints")
  public List<Row> endpoints(
      @PathParam("application") String application,
      @PathParam("component") String component,
      @QueryParam("environment") String environment) {
    Access.readApplication(client, ModuleApiFilter.caller(request), application);
    List<Row> out = new ArrayList<>();
    for (ReleaseBinding b :
        client
            .resources(ReleaseBinding.class)
            .inNamespace("app-" + application)
            .list()
            .getItems()) {
      if (!component.equals(b.getSpec().component)
          && (b.getStatus() == null
              || b.getStatus().release == null
              || !b.getStatus().release.startsWith(component + "-"))) {
        continue;
      }
      if (environment != null
          && !environment.isBlank()
          && !environment.equals(b.getSpec().environment)) {
        continue;
      }
      Sections.Status st =
          b.getStatus() == null
              ? null
              : Extensions.get(b.getStatus().extensions, Sections.MODULE, Sections.Status.class);
      out.add(
          new Row(
              component,
              b.getSpec().environment,
              b.getMetadata().getName(),
              st == null ? List.of() : st.endpoints,
              st == null ? List.of() : st.connections));
    }
    out.sort(java.util.Comparator.comparing(Row::environment));
    return out;
  }

  /** Every component's connections in the application: the dependency graph. */
  @GET
  @Path("/graph")
  public List<Row> graph(
      @PathParam("application") String application, @QueryParam("environment") String environment) {
    Access.readApplication(client, ModuleApiFilter.caller(request), application);
    List<Row> out = new ArrayList<>();
    for (ReleaseBinding b :
        client
            .resources(ReleaseBinding.class)
            .inNamespace("app-" + application)
            .list()
            .getItems()) {
      if (environment != null
          && !environment.isBlank()
          && !environment.equals(b.getSpec().environment)) {
        continue;
      }
      Sections.Status st =
          b.getStatus() == null
              ? null
              : Extensions.get(b.getStatus().extensions, Sections.MODULE, Sections.Status.class);
      out.add(
          new Row(
              b.getSpec().component,
              b.getSpec().environment,
              b.getMetadata().getName(),
              st == null ? List.of() : st.endpoints,
              st == null ? List.of() : st.connections));
    }
    return out;
  }
}
