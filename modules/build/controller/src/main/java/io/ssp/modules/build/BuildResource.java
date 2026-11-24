package io.ssp.modules.build;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildRunSpec;
import io.ssp.sdk.Access;
import io.ssp.sdk.Caller;
import io.ssp.sdk.ModuleApiFilter;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * The build module API (ADR-013 contract 9), which was part of the portal backend: builds of every
 * application the caller can read, builds of a component, starting one, and its logs from the
 * workflow pods on the build cluster (the hub holds the build cluster's kubeconfig).
 */
@Path("/build/v1")
@Produces(MediaType.APPLICATION_JSON)
public class BuildResource {
  private final KubernetesClient client;

  @Context ContainerRequestContext request;

  public BuildResource(KubernetesClient client) {
    this.client = client;
  }

  public record Build(
      String application,
      String component,
      String name,
      String revision,
      String phase,
      String message,
      String image,
      String startedAt,
      String completedAt,
      String cluster,
      String workflow) {
    static Build of(BuildRun r) {
      var s = r.getStatus();
      return new Build(
          r.getMetadata().getNamespace().substring(4),
          r.getSpec().component,
          r.getMetadata().getName(),
          r.getSpec().revision,
          s == null ? "Pending" : s.phase,
          s == null ? null : s.message,
          s == null ? null : s.image,
          s != null && s.startedAt != null ? s.startedAt : r.getMetadata().getCreationTimestamp(),
          s == null ? null : s.finishedAt,
          s == null ? null : s.cluster,
          s == null ? null : s.workflow);
    }
  }

  public record LogPart(String pod, String container, String log) {}

  @GET
  @Path("/builds")
  public List<Build> all() {
    Caller caller = ModuleApiFilter.caller(request);
    List<Build> out = new ArrayList<>();
    for (BuildRun r : client.resources(BuildRun.class).inAnyNamespace().list().getItems()) {
      String ns = r.getMetadata().getNamespace();
      if (ns.startsWith(Constants.APPLICATION_NAMESPACE_PREFIX)
          && Access.allowed(client, caller, "get", "build.ssp.io", "buildruns", ns)) {
        out.add(Build.of(r));
      }
    }
    out.sort(
        java.util.Comparator.comparing((Build b) -> b.startedAt() == null ? "" : b.startedAt())
            .reversed());
    return out;
  }

  @GET
  @Path("/applications/{application}/components/{component}/builds")
  public List<Build> builds(
      @PathParam("application") String application, @PathParam("component") String component) {
    Access.require(
        client,
        ModuleApiFilter.caller(request),
        "get",
        "build.ssp.io",
        "buildruns",
        "app-" + application);
    return client
        .resources(BuildRun.class)
        .inNamespace("app-" + application)
        .withLabel(Constants.LABEL_COMPONENT, component)
        .list()
        .getItems()
        .stream()
        .map(Build::of)
        .sorted(
            java.util.Comparator.comparing((Build b) -> b.startedAt() == null ? "" : b.startedAt())
                .reversed())
        .toList();
  }

  public record Start(String revision) {}

  /** Starts a build at a commit, or at the commit Flux fetched last. */
  @POST
  @Path("/applications/{application}/components/{component}/builds")
  @jakarta.ws.rs.Consumes(MediaType.APPLICATION_JSON)
  @SuppressWarnings("unchecked")
  public Build start(
      @PathParam("application") String application,
      @PathParam("component") String component,
      Start body) {
    String ns = "app-" + application;
    Access.require(
        client, ModuleApiFilter.caller(request), "create", "build.ssp.io", "buildruns", ns);
    String revision = body == null ? null : body.revision();
    if (revision == null || revision.isBlank()) {
      var repo =
          client
              .genericKubernetesResources("source.toolkit.fluxcd.io/v1", "GitRepository")
              .inNamespace(ns)
              .withName("application")
              .get();
      if (repo != null
          && repo.getAdditionalProperties().get("status") instanceof Map<?, ?> st
          && ((Map<String, Object>) st).get("artifact") instanceof Map<?, ?> artifact) {
        String rev = String.valueOf(artifact.get("revision"));
        revision = rev.contains(":") ? rev.substring(rev.lastIndexOf(':') + 1) : rev;
      }
    }
    if (revision == null || !revision.matches("[0-9a-f]{7,40}")) {
      throw new BadRequestException(
          "no commit to build: give a revision, or wait for Flux to fetch the repository");
    }
    BuildRun run = new BuildRun();
    run.setMetadata(
        new ObjectMetaBuilder()
            .withGenerateName(component + "-" + revision.substring(0, 7) + "-")
            .withNamespace(ns)
            .withLabels(Map.of(Constants.LABEL_COMPONENT, component))
            .build());
    BuildRunSpec spec = new BuildRunSpec();
    spec.component = component;
    spec.revision = revision;
    run.setSpec(spec);
    return Build.of(client.resources(BuildRun.class).inNamespace(ns).resource(run).create());
  }

  @GET
  @Path("/applications/{application}/builds/{build}/logs")
  public List<LogPart> logs(
      @PathParam("application") String application,
      @PathParam("build") String build,
      @QueryParam("tail") Integer tail) {
    String ns = "app-" + application;
    Access.require(client, ModuleApiFilter.caller(request), "get", "build.ssp.io", "buildruns", ns);
    BuildRun run = client.resources(BuildRun.class).inNamespace(ns).withName(build).get();
    if (run == null) {
      throw new NotFoundException("build " + build + " not found");
    }
    if (run.getStatus() == null
        || run.getStatus().cluster == null
        || run.getStatus().workflow == null) {
      throw new BadRequestException("build " + build + " has not started on a build cluster");
    }
    String cluster = run.getStatus().cluster;
    Secret secret = client.secrets().inNamespace(cluster).withName(cluster + "-kubeconfig").get();
    if (secret == null || secret.getData() == null || !secret.getData().containsKey("value")) {
      throw new BadRequestException("no kubeconfig for build cluster " + cluster);
    }
    String kubeconfig =
        new String(
            Base64.getDecoder().decode(secret.getData().get("value")), StandardCharsets.UTF_8);
    List<LogPart> out = new ArrayList<>();
    try (KubernetesClient remote =
        new KubernetesClientBuilder().withConfig(Config.fromKubeconfig(kubeconfig)).build()) {
      for (Pod p :
          remote
              .pods()
              .inNamespace("ssp-builds")
              .withLabel("workflows.argoproj.io/workflow", run.getStatus().workflow)
              .list()
              .getItems()) {
        List<String> containers = new ArrayList<>();
        p.getSpec().getInitContainers().forEach(c -> containers.add(c.getName()));
        p.getSpec().getContainers().forEach(c -> containers.add(c.getName()));
        for (String c : containers) {
          String log;
          try {
            log =
                remote
                    .pods()
                    .inNamespace("ssp-builds")
                    .withName(p.getMetadata().getName())
                    .inContainer(c)
                    .tailingLines(tail == null ? 500 : Math.min(tail, 5000))
                    .getLog();
          } catch (RuntimeException e) {
            log = "(no log: " + e.getMessage() + ")";
          }
          out.add(new LogPart(p.getMetadata().getName(), c, log));
        }
      }
    }
    return out;
  }
}
