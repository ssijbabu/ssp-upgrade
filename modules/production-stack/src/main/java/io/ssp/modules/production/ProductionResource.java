package io.ssp.modules.production;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.modules.production.api.ProductionLink;
import io.ssp.sdk.Access;
import io.ssp.sdk.Caller;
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
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * The production-stack API (ADR-009, ADR-013 contract 9), which was the portal backend's
 * production.ts and export.ts: what runs and waits in production (read from the pr hub), exporting
 * a release, and rolling production back. Changes are pull requests to the releases repository that
 * an Operator approves.
 */
@Path("/production/v1")
@Produces(MediaType.APPLICATION_JSON)
public class ProductionResource {
  static final String EXPORT_SCHEMA = "1";

  private final KubernetesClient client;

  @Context ContainerRequestContext request;

  public ProductionResource(KubernetesClient client) {
    this.client = client;
  }

  public record Row(
      String application,
      String component,
      String binding,
      String environment,
      String release,
      String pendingRelease,
      String previousRelease,
      String state,
      String message,
      List<Map<String, String>> clusters,
      JsonNode extensions) {}

  public record Result(String release, String pullRequest) {}

  public record ExportRequest(String release, String from) {}

  /** The hub's stack (np, pr), from the chart: on pr, production is this hub. */
  @org.eclipse.microprofile.config.inject.ConfigProperty(name = "ssp.stack", defaultValue = "np")
  String stack;

  /**
   * What runs in production and what waits. On the np hub, through the ProductionLink (read-only);
   * on the production hub itself, its own bindings in its production environments.
   */
  @GET
  @Path("/view")
  public List<Row> view(@QueryParam("application") String application) {
    Caller caller = ModuleApiFilter.caller(request);
    ProductionLink link = client.resources(ProductionLink.class).withName("production").get();
    List<Row> out = new ArrayList<>();
    if (link == null && "pr".equals(stack)) {
      java.util.Set<String> production = new java.util.HashSet<>();
      for (var e : client.resources(io.ssp.api.v1alpha1.Environment.class).list().getItems()) {
        if (e.getSpec() != null && Boolean.TRUE.equals(e.getSpec().production)) {
          production.add(e.getMetadata().getName());
        }
      }
      collect(client, production, application, caller, out);
    } else {
      if (link == null) {
        link(); // 503: this hub is not linked to production
      }
      try (KubernetesClient pr = productionHub(link)) {
        collect(pr, java.util.Set.of(link.getSpec().environment), application, caller, out);
      }
    }
    out.sort(
        java.util.Comparator.comparing((Row r) -> r.pendingRelease() == null ? 1 : 0)
            .thenComparing(Row::application)
            .thenComparing(Row::component));
    return out;
  }

  /** A production environment, as the portal's pipeline needs it. */
  public record ProductionEnvironment(String name, String stack, boolean production) {}

  /**
   * Production's environments (ADR-009), so the portal on the np hub can show them in the pipeline:
   * on the np hub those of the linked production hub (read-only), on the production hub its own.
   * Readable by whoever may read environments on this hub.
   */
  @GET
  @Path("/environments")
  public List<ProductionEnvironment> environments() {
    Access.require(client, ModuleApiFilter.caller(request), "list", "ssp.io", "environments", null);
    ProductionLink link = client.resources(ProductionLink.class).withName("production").get();
    List<io.ssp.api.v1alpha1.Environment> envs;
    if (link == null && "pr".equals(stack)) {
      envs = client.resources(io.ssp.api.v1alpha1.Environment.class).list().getItems();
    } else {
      if (link == null) {
        link(); // 503: this hub is not linked to production
      }
      try (KubernetesClient pr = productionHub(link)) {
        envs = pr.resources(io.ssp.api.v1alpha1.Environment.class).list().getItems();
      }
    }
    return envs.stream()
        .filter(e -> e.getSpec() != null && e.getSpec().production)
        .map(e -> new ProductionEnvironment(e.getMetadata().getName(), e.getSpec().stack, true))
        .sorted(java.util.Comparator.comparing(ProductionEnvironment::name))
        .toList();
  }

  /** Bindings of the hub in these environments that the caller may read on this hub. */
  private void collect(
      KubernetesClient hub,
      java.util.Set<String> environments,
      String application,
      Caller caller,
      List<Row> out) {
    for (ReleaseBinding b :
        hub.resources(ReleaseBinding.class).inAnyNamespace().list().getItems()) {
      String ns = b.getMetadata().getNamespace();
      if (!environments.contains(b.getSpec().environment) || !ns.startsWith("app-")) {
        continue;
      }
      if (application != null && !application.isBlank() && !ns.equals("app-" + application)) {
        continue;
      }
      // Visible to whoever may read the application on this hub.
      if (!Access.allowed(client, caller, "get", "ssp.io", "releasebindings", ns)) {
        continue;
      }
      out.add(row(b));
    }
  }

  static Row row(ReleaseBinding b) {
    var st = b.getStatus();
    var ready = st == null ? null : Conditions.find(st.conditions, Conditions.READY).orElse(null);
    var rendered =
        st == null ? null : Conditions.find(st.conditions, Conditions.RENDERED).orElse(null);
    boolean failed = rendered != null && "False".equals(rendered.getStatus());
    String state =
        ready != null && "True".equals(ready.getStatus())
            ? "Ready"
            : failed ? rendered.getReason() : ready == null ? "Unknown" : ready.getReason();
    List<Map<String, String>> clusters = new ArrayList<>();
    if (st != null) {
      st.clusters.forEach(c ->
          clusters.add(Map.of("name", c.name, "state", c.state == null ? "Unknown" : c.state)));
    }
    return new Row(
        b.getMetadata().getNamespace().substring(4),
        b.getSpec().component,
        b.getMetadata().getName(),
        b.getSpec().environment,
        st == null ? null : st.release,
        st == null ? null : st.pendingRelease,
        previous(b),
        state,
        failed ? rendered.getMessage() : ready == null ? "" : ready.getMessage(),
        clusters,
        st == null ? null : Extensions.tree(st.extensions));
  }

  /** The release the binding ran before the current one: the target of a rollback. */
  static String previous(ReleaseBinding b) {
    if (b.getStatus() == null || b.getStatus().history == null) {
      return null;
    }
    String current = b.getStatus().release;
    var h = b.getStatus().history;
    for (int i = h.size() - 1; i >= 0; i--) {
      if (!h.get(i).release.equals(current)) {
        return h.get(i).release;
      }
    }
    return null;
  }

  /**
   * Exports a release that runs Ready in {@code from} (te): a pull request to the releases
   * repository.
   */
  @POST
  @Path("/applications/{application}/components/{component}/export")
  @Consumes(MediaType.APPLICATION_JSON)
  public Result export(
      @PathParam("application") String application,
      @PathParam("component") String component,
      ExportRequest body) {
    String ns = "app-" + application;
    Access.require(
        client, ModuleApiFilter.caller(request), "update", "ssp.io", "releasebindings", ns);
    String from = body == null || body.from() == null ? "te" : body.from();
    ReleaseBinding source =
        client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems().stream()
            .filter(b ->
                from.equals(b.getSpec().environment) && component.equals(b.getSpec().component))
            .findFirst()
            .orElseThrow(() -> new BadRequestException(component + " has no binding in " + from));
    String release =
        body != null && body.release() != null
            ? body.release()
            : source.getStatus() == null ? null : source.getStatus().release;
    ComponentRelease r =
        release == null
            ? null
            : client.resources(ComponentRelease.class).inNamespace(ns).withName(release).get();
    if (r == null) {
      throw new BadRequestException("release " + release + " not found");
    }
    if (!release.equals(source.getStatus().release)
        || !Conditions.isTrue(source.getStatus().conditions, Conditions.READY)) {
      throw new BadRequestException("release " + release + " is not running Ready in " + from);
    }
    JsonNode build = r.getSpec().extensions == null ? null : r.getSpec().extensions.get("build");
    if (r.getSpec().sourceCommit == null || build == null || !build.hasNonNull("repository")) {
      throw new BadRequestException(
          "release "
              + release
              + " has no recorded commit, build or repository, so production cannot rebuild it");
    }
    ProductionLink link = link();
    String env = link.getSpec().environment;
    String dir = "apps/" + application + "/";
    String releaseYaml = exportedRelease(r);
    try {
      Git git = git();
      var pr =
          git.pullRequest(
              git.role(Git.RELEASES),
              "export/" + component + "-" + release,
              List.of(
                  new Git.Change(
                      dir + "releases/" + release + ".yaml",
                      existing -> existing != null ? existing : releaseYaml),
                  new Git.Change(
                      dir + "bindings/" + component + "-" + env + ".yaml",
                      existing -> binding(existing, ns, component, env, release)),
                  new Git.Change(
                      dir + "evidence/" + release + ".md",
                      existing -> evidence(r, source, application, from, env))),
              "Export " + release + " to " + env,
              evidence(r, source, application, from, env));
      return new Result(release, pr.url);
    } catch (java.io.IOException e) {
      throw new BadRequestException(e.getMessage());
    }
  }

  /**
   * Rolls production back to the release it ran before: a pull request to the releases repository.
   */
  @POST
  @Path("/applications/{application}/components/{component}/rollback")
  public Result rollback(
      @PathParam("application") String application, @PathParam("component") String component) {
    String ns = "app-" + application;
    Access.require(
        client, ModuleApiFilter.caller(request), "update", "ssp.io", "releasebindings", ns);
    ProductionLink link = link();
    String env = link.getSpec().environment;
    ReleaseBinding b;
    try (KubernetesClient pr = productionHub(link)) {
      b = pr.resources(ReleaseBinding.class).inNamespace(ns).withName(component + "-" + env).get();
    }
    String prev = b == null ? null : previous(b);
    if (prev == null) {
      throw new BadRequestException(component + " has no earlier release in " + env);
    }
    String dir = "apps/" + application + "/";
    try {
      Git git = git();
      var releases = git.role(Git.RELEASES);
      if (git.file(releases, dir + "releases/" + prev + ".yaml") == null) {
        throw new BadRequestException("release " + prev + " is not in " + releases.name());
      }
      var pr =
          git.pullRequest(
              releases,
              "rollback/" + component + "-" + env + "-" + prev,
              List.of(
                  new Git.Change(
                      dir + "bindings/" + component + "-" + env + ".yaml",
                      existing -> binding(existing, ns, component, env, prev))),
              "Roll back " + component + " in " + env + " to " + prev,
              "Rolls `"
                  + component
                  + "` in `"
                  + env
                  + "` back to `"
                  + prev
                  + "`, the release it ran before.");
      return new Result(prev, pr.url);
    } catch (java.io.IOException e) {
      throw new BadRequestException(e.getMessage());
    }
  }

  static String exportedRelease(ComponentRelease r) {
    var out = Serialization.jsonMapper().createObjectNode();
    out.put("apiVersion", "ssp.io/v1beta2");
    out.put("kind", "ComponentRelease");
    var meta = out.putObject("metadata");
    meta.put("name", r.getMetadata().getName());
    meta.put("namespace", r.getMetadata().getNamespace());
    if (r.getMetadata().getLabels() != null) {
      meta.set("labels", Serialization.jsonMapper().valueToTree(r.getMetadata().getLabels()));
    }
    var ann = meta.putObject("annotations");
    ann.put("ssp.io/exported-from", "np");
    ann.put("ssp.io/export-schema", EXPORT_SCHEMA);
    if (r.getSpec().workload != null
        && r.getSpec().workload.container != null
        && r.getSpec().workload.container.image != null) {
      ann.put("ssp.io/exported-image", r.getSpec().workload.container.image);
    }
    out.set("spec", Serialization.jsonMapper().valueToTree(r.getSpec()));
    return "# Exported (as kubectl ssp release export); production rebuilds sourceCommit.\n"
        + Serialization.asYaml(out).replaceFirst("^---\n", "");
  }

  static String binding(String existing, String ns, String component, String env, String release) {
    if (existing != null && !existing.isBlank()) {
      var m =
          java.util.regex.Pattern.compile("(?m)^([ \\t]+)release:[ \\t]*\\S+[ \\t]*$")
              .matcher(existing);
      if (m.find()) {
        return m.replaceFirst(m.group(1) + "release: " + release);
      }
    }
    return String.join(
        "\n",
        "# Exported (as kubectl ssp release export).",
        "apiVersion: ssp.io/v1beta2",
        "kind: ReleaseBinding",
        "metadata:",
        "  name: " + component + "-" + env,
        "  namespace: " + ns,
        "spec:",
        "  component: " + component,
        "  environment: " + env,
        "  release: " + release,
        "");
  }

  static String evidence(
      ComponentRelease r, ReleaseBinding source, String application, String from, String to) {
    StringBuilder sb = new StringBuilder();
    sb.append("## Release ").append(r.getMetadata().getName()).append("\n\n| | |\n|---|---|\n");
    sb.append("| Application | ").append(application).append(" |\n");
    sb.append("| Component | ").append(r.getSpec().component).append(" |\n");
    sb.append("| Source commit | `").append(r.getSpec().sourceCommit).append("` |\n");
    sb.append("| Image in ")
        .append(from)
        .append(" | `")
        .append(
            r.getSpec().workload == null || r.getSpec().workload.container == null
                ? ""
                : r.getSpec().workload.container.image)
        .append("` |\n");
    sb.append("| Target | environment `")
        .append(to)
        .append("`; production rebuilds the commit |\n\n");
    sb.append("### Health in ").append(from).append("\n\n| Cluster | State |\n|---|---|\n");
    source
        .getStatus()
        .clusters
        .forEach(c -> sb.append("| ").append(c.name).append(" | ").append(c.state).append(" |\n"));
    sb.append(
        "\nApproving merges the release; production applies it in its next change window, after rebuilding the commit.\n");
    return sb.toString();
  }

  ProductionLink link() {
    ProductionLink link = client.resources(ProductionLink.class).withName("production").get();
    if (link == null) {
      throw new ServiceUnavailableException("no ProductionLink \"production\" on this hub");
    }
    return link;
  }

  KubernetesClient productionHub(ProductionLink link) {
    String kubeconfig = secretValue(link.getSpec().hub.kubeconfigSecret, "value");
    return new KubernetesClientBuilder().withConfig(Config.fromKubeconfig(kubeconfig)).build();
  }

  /** The releases repository is PlatformRepositories' releases role, on its host (ADR-015). */
  Git git() {
    return new Git(client);
  }

  private String secretValue(String ref, String key) {
    String[] p = ref.split("/");
    Secret s = client.secrets().inNamespace(p[0]).withName(p[1]).get();
    if (s == null || s.getData() == null || !s.getData().containsKey(key)) {
      throw new ServiceUnavailableException("secret " + ref + " has no " + key);
    }
    return new String(Base64.getDecoder().decode(s.getData().get(key)), StandardCharsets.UTF_8);
  }

  static Application unused() {
    return null;
  }
}
