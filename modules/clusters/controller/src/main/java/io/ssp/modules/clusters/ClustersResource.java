package io.ssp.modules.clusters;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.sdk.Access;
import io.ssp.sdk.Caller;
import io.ssp.sdk.ModuleApiFilter;
import io.ssp.sdk.OcmObjects;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The clusters module API (ADR-013 contract 9), which were routes of the portal backend: cluster
 * requests and their state, cluster types, and add-on health across the fleet.
 */
@Path("/clusters/v1")
@Produces(MediaType.APPLICATION_JSON)
public class ClustersResource {
  private final KubernetesClient client;

  @Context ContainerRequestContext request;

  public ClustersResource(KubernetesClient client) {
    this.client = client;
  }

  public record AddOnRow(
      String cluster, String name, boolean available, boolean degraded, String message) {}

  private Caller caller() {
    return ModuleApiFilter.caller(request);
  }

  @GET
  @Path("/clusters")
  public List<KubernetesCluster> clusters() {
    Access.require(client, caller(), "list", "clusters.ssp.io", "kubernetesclusters", null);
    return client.resources(KubernetesCluster.class).list().getItems();
  }

  @GET
  @Path("/clusters/{name}")
  public KubernetesCluster cluster(@PathParam("name") String name) {
    Access.require(client, caller(), "get", "clusters.ssp.io", "kubernetesclusters", null);
    KubernetesCluster c = client.resources(KubernetesCluster.class).withName(name).get();
    if (c == null) {
      throw new NotFoundException("cluster " + name + " not found");
    }
    return c;
  }

  @GET
  @Path("/clusters/{name}/addons")
  public List<GenericKubernetesResource> addOns(@PathParam("name") String name) {
    Access.require(client, caller(), "get", "clusters.ssp.io", "kubernetesclusters", null);
    return client
        .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_ADDON_CONTEXT)
        .inNamespace(name)
        .list()
        .getItems();
  }

  /** Every add-on of every cluster, one row each (fleet health). */
  @GET
  @Path("/addons")
  @SuppressWarnings("unchecked")
  public List<AddOnRow> allAddOns() {
    Access.require(client, caller(), "list", "clusters.ssp.io", "kubernetesclusters", null);
    List<AddOnRow> out = new ArrayList<>();
    for (GenericKubernetesResource a :
        client
            .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_ADDON_CONTEXT)
            .inAnyNamespace()
            .list()
            .getItems()) {
      boolean available = false;
      boolean degraded = false;
      String message = "";
      if (a.getAdditionalProperties().get("status") instanceof Map<?, ?> st) {
        for (Object o :
            (List<Object>) ((Map<String, Object>) st).getOrDefault("conditions", List.of())) {
          Map<String, Object> c = (Map<String, Object>) o;
          if ("Available".equals(c.get("type"))) {
            available = "True".equals(c.get("status"));
            message = String.valueOf(c.getOrDefault("message", ""));
          }
          if ("Degraded".equals(c.get("type"))) {
            degraded = "True".equals(c.get("status"));
          }
        }
      }
      out.add(
          new AddOnRow(
              a.getMetadata().getNamespace(),
              a.getMetadata().getName(),
              available,
              degraded,
              message));
    }
    return out;
  }

  @GET
  @Path("/cluster-types")
  public List<ClusterType> clusterTypes() {
    return client.resources(ClusterType.class).list().getItems();
  }
}
