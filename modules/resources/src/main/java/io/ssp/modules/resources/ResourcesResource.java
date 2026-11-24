package io.ssp.modules.resources;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.modules.resources.api.ClusterResourceType;
import io.ssp.modules.resources.api.Resource;
import io.ssp.sdk.Access;
import io.ssp.sdk.ModuleApiFilter;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.util.List;

/** The resources module API (ADR-013 contract 9), which was a route of the portal backend. */
@Path("/resources/v1")
@Produces(MediaType.APPLICATION_JSON)
public class ResourcesResource {
  private final KubernetesClient client;

  @Context ContainerRequestContext request;

  public ResourcesResource(KubernetesClient client) {
    this.client = client;
  }

  public record Row(
      String name,
      String type,
      String environment,
      String state,
      String message,
      java.util.Map<String, String> outputs) {}

  @GET
  @Path("/applications/{application}/resources")
  public List<Row> resources(@PathParam("application") String application) {
    Access.require(
        client,
        ModuleApiFilter.caller(request),
        "get",
        "resources.ssp.io",
        "resources",
        "app-" + application);
    return client
        .resources(Resource.class)
        .inNamespace("app-" + application)
        .list()
        .getItems()
        .stream()
        .map(r -> {
          var ready =
              r.getStatus() == null
                  ? null
                  : io.ssp.api.v1alpha1.Conditions.find(
                          r.getStatus().conditions, io.ssp.api.v1alpha1.Conditions.READY)
                      .orElse(null);
          return new Row(
              r.getMetadata().getName(),
              r.getSpec().type,
              r.getSpec().environment,
              ready == null
                  ? "Unknown"
                  : "True".equals(ready.getStatus()) ? "Ready" : ready.getReason(),
              ready == null ? "" : ready.getMessage(),
              // Output names only: values can be secrets.
              r.getStatus() == null
                  ? java.util.Map.of()
                  : r.getStatus().outputs.keySet().stream()
                      .collect(java.util.stream.Collectors.toMap(k -> k, k -> "")));
        })
        .sorted(java.util.Comparator.comparing(Row::name))
        .toList();
  }

  @GET
  @Path("/types")
  public List<String> types() {
    return client.resources(ClusterResourceType.class).list().getItems().stream()
        .map(t -> t.getMetadata().getName())
        .sorted()
        .toList();
  }
}
