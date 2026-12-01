package io.ssp.modules.delivery;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.Access;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.ModuleApiFilter;
import io.ssp.sdk.git.Git;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The progressive-delivery API (ADR-013 contract 9): canaries per environment, and changing a
 * canary's traffic, which is a pull request to the application's repository like every deploy.
 */
@Path("/delivery/v1/applications/{application}/components/{component}")
@Produces(MediaType.APPLICATION_JSON)
public class DeliveryResource {
  private final KubernetesClient client;

  @Context ContainerRequestContext request;

  public DeliveryResource(KubernetesClient client) {
    this.client = client;
  }

  public record Rollout(
      String environment, String release, String canaryRelease, Integer canaryWeight) {}

  public record TrafficChange(String environment, String canaryRelease, Integer canaryWeight) {}

  public record Result(String pullRequest) {}

  @GET
  @Path("/rollouts")
  public List<Rollout> rollouts(
      @PathParam("application") String application, @PathParam("component") String component) {
    Access.readApplication(client, ModuleApiFilter.caller(request), application);
    return client
        .resources(ReleaseBinding.class)
        .inNamespace("app-" + application)
        .list()
        .getItems()
        .stream()
        .filter(b -> component.equals(b.getSpec().component))
        .map(b -> {
          CanaryHook.Section s =
              Extensions.get(b.getSpec().extensions, CanaryHook.MODULE, CanaryHook.Section.class);
          return new Rollout(
              b.getSpec().environment,
              b.getStatus() == null ? null : b.getStatus().release,
              s == null || s.traffic == null ? null : s.traffic.canaryRelease,
              s == null || s.traffic == null ? null : s.traffic.canaryWeight);
        })
        .sorted(java.util.Comparator.comparing(Rollout::environment))
        .toList();
  }

  /** Sets (or, with no canaryRelease, ends) the canary of an environment: a pull request. */
  @POST
  @Path("/traffic")
  @Consumes(MediaType.APPLICATION_JSON)
  @SuppressWarnings("unchecked")
  public Result traffic(
      @PathParam("application") String application,
      @PathParam("component") String component,
      TrafficChange change) {
    String ns = "app-" + application;
    Access.require(
        client, ModuleApiFilter.caller(request), "update", "ssp.io", "releasebindings", ns);
    if (change == null
        || change.environment() == null
        || !change.environment().matches("^[a-z0-9-]+$")) {
      throw new BadRequestException("give the environment");
    }
    if (change.canaryWeight() != null
        && (change.canaryWeight() < 0 || change.canaryWeight() > 100)) {
      throw new BadRequestException("canaryWeight is 0 to 100");
    }
    Application app = client.resources(Application.class).withName(application).get();
    if (app == null || app.getSpec().repository == null) {
      throw new BadRequestException("application " + application + " has no repository");
    }
    String path = "deploy/bindings/" + change.environment() + "/" + component + ".yaml";
    try {
      // The application's repository on its own Git host (ADR-015).
      Git git = new Git(client);
      var repo = git.application(app);
      String title =
          change.canaryRelease() == null
              ? "End the canary of " + component + " in " + change.environment()
              : "Canary "
                  + change.canaryRelease()
                  + " at "
                  + change.canaryWeight()
                  + " % in "
                  + change.environment();
      var pr =
          git.pullRequest(
              repo,
              "canary/" + component + "-" + change.environment(),
              List.of(
                  new Git.Change(
                      path,
                      existing -> {
                        if (existing == null) {
                          throw new BadRequestException(
                              path + " is not in " + repo.name() + ": deploy the component first");
                        }
                        Map<String, Object> doc = Serialization.unmarshal(existing, Map.class);
                        Map<String, Object> spec =
                            (Map<String, Object>)
                                doc.computeIfAbsent("spec", k -> new LinkedHashMap<>());
                        Map<String, Object> ext =
                            (Map<String, Object>)
                                spec.computeIfAbsent("extensions", k -> new LinkedHashMap<>());
                        if (change.canaryRelease() == null) {
                          ext.remove(CanaryHook.MODULE);
                          if (ext.isEmpty()) {
                            spec.remove("extensions");
                          }
                        } else {
                          ext.put(
                              CanaryHook.MODULE,
                              Map.of(
                                  "traffic",
                                  Map.of(
                                      "canaryRelease",
                                      change.canaryRelease(),
                                      "canaryWeight",
                                      change.canaryWeight() == null ? 10 : change.canaryWeight())));
                        }
                        return Serialization.asYaml(doc).replaceFirst("^---\\n", "");
                      })),
              title,
              title + ". Opened from the portal's Traffic tab (progressive-delivery module).");
      return new Result(pr.url);
    } catch (java.io.IOException e) {
      throw new BadRequestException(e.getMessage());
    }
  }
}
