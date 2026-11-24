package io.ssp.modules.identity;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ReleaseBinding;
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
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** The identity module API: the SPIFFE IDs a component's workloads get, per environment. */
@Path("/identity/v1")
@Produces(MediaType.APPLICATION_JSON)
public class IdentityResource {
  private final KubernetesClient client;
  private final String trustDomain;

  @Context ContainerRequestContext request;

  public IdentityResource(
      KubernetesClient client,
      @ConfigProperty(name = "ssp.identity.trust-domain", defaultValue = "np.ssp.internal")
          String trustDomain) {
    this.client = client;
    this.trustDomain = trustDomain;
  }

  public record Id(String environment, String spiffeId) {}

  @GET
  @Path("/applications/{application}/components/{component}")
  public List<Id> ids(
      @PathParam("application") String application, @PathParam("component") String component) {
    Access.readApplication(client, ModuleApiFilter.caller(request), application);
    return client
        .resources(ReleaseBinding.class)
        .inNamespace("app-" + application)
        .list()
        .getItems()
        .stream()
        .filter(b -> component.equals(b.getSpec().component))
        .map(b ->
            new Id(
                b.getSpec().environment,
                "spiffe://" + trustDomain + "/ns/" + application + "/sa/" + component))
        .toList();
  }
}
