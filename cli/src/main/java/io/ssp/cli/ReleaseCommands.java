package io.ssp.cli;

import io.fabric8.kubernetes.api.model.ObjectMeta;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import io.ssp.modules.build.api.BuildRun;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code kubectl ssp release export} (plan week 12, AT-7): the only step from non-production to
 * production. It writes the frozen release, the {@code pr} binding and the evidence into a branch
 * of the {@code releases-pr} repository and opens a pull request as the developer; an Operator
 * approves it (SR-9). Nothing else crosses between the stacks (SR-3): production rebuilds the
 * recorded commit.
 */
@Command(
    name = "release",
    description = "Releases across stacks.",
    subcommands = {ReleaseCommands.Export.class, ReleaseCommands.ExportResource.class})
public class ReleaseCommands {

  /** The export format version this command writes. */
  static final String SCHEMA = "1";

  @Command(
      name = "export",
      description = {
        "Export a release that is healthy in --from to production, as a pull request to the",
        "releases-pr repository (your Git login on its host: gh, glab, az, or GITEA_TOKEN for Gitea)."
      })
  public static class Export implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "ComponentRelease, for example checkout-api-7f9c2e1a3b.")
    String release;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Option(
        names = "--from",
        defaultValue = "te",
        description = "Where it must be healthy (default te).")
    String from;

    @Option(names = "--to", defaultValue = "pr", description = "Target environment (default pr).")
    String to;

    @Option(
        names = "--repo",
        required = true,
        description = "Checkout of the releases-pr repository.")
    Path repo;

    @Option(names = "--base", defaultValue = "main", description = "Base branch (default main).")
    String base;

    @Option(names = "--no-push", description = "Commit on a local branch only.")
    boolean noPush;

    @Override
    public Integer call() throws Exception {
      String ns = Constants.APPLICATION_NAMESPACE_PREFIX + application;
      ComponentRelease r =
          client.resources(ComponentRelease.class).inNamespace(ns).withName(release).get();
      if (r == null) {
        System.err.println("error: no ComponentRelease " + release + " in " + ns);
        return 2;
      }
      String accepted = acceptedSchemas(repo);
      if (accepted != null && !List.of(accepted.split(",")).contains(SCHEMA)) {
        System.err.println(
            "error: the target stack reads export schema "
                + accepted
                + ", this kubectl-ssp writes "
                + SCHEMA
                + "; use the kubectl-ssp version production runs");
        return 2;
      }
      io.ssp.modules.build.api.BuildSpec buildSpec = build(r);
      if (buildSpec != null && buildSpec.repository == null) {
        // Production rebuilds from Git, so the release must say which repository.
        io.ssp.api.v1alpha1.Application app =
            client.resources(io.ssp.api.v1alpha1.Application.class).withName(application).get();
        if (app != null && app.getSpec().repository != null) {
          buildSpec.repository = app.getSpec().repository.url;
          r.getSpec()
              .extensions
              .put(
                  io.ssp.modules.build.api.BuildSpec.SECTION,
                  io.fabric8.kubernetes.client.utils.Serialization.jsonMapper()
                      .valueToTree(buildSpec));
        }
      }
      if (r.getSpec().sourceCommit == null || buildSpec == null || buildSpec.repository == null) {
        System.err.println(
            "error: release "
                + release
                + " has no recorded commit, build or repository, so production cannot rebuild it");
        return 2;
      }
      ReleaseBinding source =
          client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems().stream()
              .filter(b -> from.equals(b.getSpec().environment))
              .filter(b -> b.getStatus() != null && release.equals(b.getStatus().release))
              .findFirst()
              .orElse(null);
      if (source == null || !Conditions.isTrue(source.getStatus().conditions, Conditions.READY)) {
        System.err.println("error: release " + release + " is not running Ready in " + from);
        return 2;
      }
      BuildRun build =
          client.resources(BuildRun.class).inNamespace(ns).list().getItems().stream()
              .filter(b -> r.getSpec().sourceCommit.equals(b.getSpec().revision))
              .filter(b -> b.getStatus() != null && "Succeeded".equals(b.getStatus().phase))
              .findFirst()
              .orElse(null);

      String dir = "apps/" + application + "/";
      String component = r.getSpec().component;
      Map<String, UnaryOperator<String>> files = new LinkedHashMap<>();
      files.put(dir + "releases/" + release + ".yaml", existing -> exported(r, "np"));
      files.put(
          dir + "bindings/" + component + "-" + to + ".yaml",
          existing -> binding(existing, ns, component, to, release));
      String evidence = evidence(r, source, build, application, from, to);
      files.put(dir + "evidence/" + release + ".md", existing -> evidence);
      String result =
          GitRepo.on(repo, client)
              .proposeEdits(
                  files,
                  "export/" + release + "-" + to,
                  base,
                  "Release " + component + " " + release + " to " + to,
                  evidence,
                  !noPush);
      System.out.println(result);
      return 0;
    }
  }

  @Command(
      name = "export-resource",
      description = {
        "Export a managed resource to production (plan week 21): the Resource as it is in --from,",
        "for --to, as a pull request to releases-pr (an Operator approves it)."
      })
  public static class ExportResource implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Resource, for example orders-db-te.")
    String resource;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Option(names = "--to", defaultValue = "pr", description = "Target environment (default pr).")
    String to;

    @Option(
        names = "--name",
        description = "Name in production (default: the name with the environment replaced).")
    String name;

    @Option(
        names = "--repo",
        required = true,
        description = "Checkout of the releases-pr repository.")
    Path repo;

    @Option(names = "--base", defaultValue = "main", description = "Base branch (default main).")
    String base;

    @Option(names = "--no-push", description = "Commit on a local branch only.")
    boolean noPush;

    @Override
    public Integer call() throws Exception {
      String ns = Constants.APPLICATION_NAMESPACE_PREFIX + application;
      // Resources are the resources module's kind (resources.ssp.io).
      io.fabric8.kubernetes.api.model.GenericKubernetesResource r =
          client
              .genericKubernetesResources("resources.ssp.io/v1beta2", "Resource")
              .inNamespace(ns)
              .withName(resource)
              .get();
      if (r == null) {
        System.err.println("error: no Resource " + resource + " in " + ns);
        return 2;
      }
      Map<String, Object> rspec = spec(r);
      String target =
          name != null
              ? name
              : resourceName(resource, String.valueOf(rspec.get("environment")), to);
      String file = "apps/" + application + "/resources/" + target + ".yaml";
      String result =
          GitRepo.on(repo, client)
              .proposeEdits(
                  Map.of(file, existing -> exportedResource(r, target, ns, to)),
                  "export/" + target,
                  base,
                  "Resource " + target + " (" + rspec.get("type") + ") in " + to,
                  "Creates "
                      + rspec.get("type")
                      + " "
                      + target
                      + " in "
                      + to
                      + ", as "
                      + resource
                      + " is in "
                      + rspec.get("environment")
                      + ".",
                  !noPush);
      System.out.println(result);
      return 0;
    }
  }

  /** orders-db-te becomes orders-db-pr; other names get -pr appended. */
  static String resourceName(String name, String from, String to) {
    return name.endsWith("-" + from)
        ? name.substring(0, name.length() - from.length()) + to
        : name + "-" + to;
  }

  /** The Resource for production: same type and parameters, the target environment, retained. */
  static String exportedResource(
      io.fabric8.kubernetes.api.model.GenericKubernetesResource r,
      String name,
      String ns,
      String to) {
    Map<String, Object> from = spec(r);
    Map<String, Object> spec = new java.util.LinkedHashMap<>();
    spec.put("type", from.get("type"));
    spec.put("environment", to);
    if (from.get("parameters") != null) {
      spec.put("parameters", from.get("parameters"));
    }
    // Production data outlives the file: removing it from releases-pr does not drop the database.
    spec.put("deletionPolicy", "Retain");
    Map<String, Object> out = new java.util.LinkedHashMap<>();
    out.put("apiVersion", "resources.ssp.io/v1beta2");
    out.put("kind", "Resource");
    out.put(
        "metadata",
        Map.of(
            "name", name,
            "namespace", ns,
            "annotations",
                Map.of(
                    Constants.ANNOTATION_EXPORTED_FROM,
                    "np",
                    Constants.ANNOTATION_EXPORT_SCHEMA,
                    SCHEMA)));
    out.put("spec", spec);
    return io.fabric8.kubernetes.client.utils.Serialization.asYaml(out).replaceFirst("^---\n", "");
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> spec(io.fabric8.kubernetes.api.model.GenericKubernetesResource r) {
    Object s = r.getAdditionalProperties().get("spec");
    return s instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  /** The build section frozen in a release (v1beta2: spec.extensions.build). */
  static io.ssp.modules.build.api.BuildSpec build(io.ssp.api.v1alpha1.ComponentRelease r) {
    var node =
        r.getSpec().extensions == null
            ? null
            : r.getSpec().extensions.get(io.ssp.modules.build.api.BuildSpec.SECTION);
    return node == null
        ? null
        : io.fabric8.kubernetes.client.utils.Serialization.jsonMapper()
            .convertValue(node, io.ssp.modules.build.api.BuildSpec.class);
  }

  /** The schemas the target repository accepts ({@code exportSchemas:} in schema.yaml), or null. */
  static String acceptedSchemas(Path repo) throws java.io.IOException {
    Path f = repo.resolve("schema.yaml");
    if (!Files.exists(f)) {
      return null;
    }
    Matcher m =
        Pattern.compile("(?m)^exportSchemas:\\s*\\[([^\\]]*)\\]")
            .matcher(Files.readString(f, StandardCharsets.UTF_8));
    return m.find() ? m.group(1).replaceAll("[\\s\"']", "") : null;
  }

  /** The release as production applies it: spec unchanged, marked as exported, no status. */
  static String exported(ComponentRelease r, String fromStack) {
    ComponentRelease out = new ComponentRelease();
    ObjectMeta m = r.getMetadata();
    Map<String, String> annotations = new LinkedHashMap<>();
    annotations.put(Constants.ANNOTATION_EXPORTED_FROM, fromStack);
    annotations.put(Constants.ANNOTATION_EXPORT_SCHEMA, SCHEMA);
    if (r.getSpec().workload != null
        && r.getSpec().workload.container != null
        && r.getSpec().workload.container.image != null) {
      annotations.put(Constants.ANNOTATION_EXPORTED_IMAGE, r.getSpec().workload.container.image);
    }
    out.setMetadata(
        new ObjectMetaBuilder()
            .withName(m.getName())
            .withNamespace(m.getNamespace())
            .withLabels(m.getLabels())
            .withAnnotations(annotations)
            .build());
    out.setSpec(r.getSpec());
    return "# Exported with kubectl ssp release export; production rebuilds sourceCommit.\n"
        + Serialization.asYaml(out).replaceFirst("^---\n", "");
  }

  private static final Pattern RELEASE = Pattern.compile("(?m)^(\\s+)release:\\s*\\S+\\s*$");

  /** The pr binding: new, or the existing file with only spec.release changed (overrides kept). */
  static String binding(String existing, String ns, String component, String env, String release) {
    if (existing != null && !existing.isBlank()) {
      Matcher m = RELEASE.matcher(existing);
      if (m.find()) {
        return m.replaceFirst(Matcher.quoteReplacement(m.group(1) + "release: " + release));
      }
    }
    return """
    # Exported with kubectl ssp release export.
    apiVersion: ssp.io/v1alpha1
    kind: ReleaseBinding
    metadata:
      name: %s-%s
      namespace: %s
    spec:
      component: %s
      environment: %s
      release: %s
    """
        .formatted(component, env, ns, component, env, release);
  }

  /** What the Operator reviews: source, build, health where it ran, target. */
  static String evidence(
      ComponentRelease r,
      ReleaseBinding source,
      BuildRun build,
      String application,
      String from,
      String to) {
    StringBuilder sb = new StringBuilder();
    sb.append("## Release ").append(r.getMetadata().getName()).append("\n\n");
    sb.append("| | |\n|---|---|\n");
    sb.append("| Application | ").append(application).append(" |\n");
    sb.append("| Component | ").append(r.getSpec().component).append(" |\n");
    sb.append("| Source commit | `").append(r.getSpec().sourceCommit).append("` |\n");
    io.ssp.modules.build.api.BuildSpec buildSpec = build(r);
    sb.append("| Build | template `")
        .append(buildSpec == null ? "" : buildSpec.template)
        .append("`, path `")
        .append(buildSpec == null || buildSpec.path == null ? "." : buildSpec.path)
        .append("` |\n");
    sb.append("| Image in ")
        .append(from)
        .append(" | `")
        .append(r.getSpec().workload.container == null ? "" : r.getSpec().workload.container.image)
        .append("` |\n");
    if (build != null) {
      sb.append("| Build run | ")
          .append(build.getMetadata().getName())
          .append(" on ")
          .append(build.getStatus().cluster)
          .append(", ")
          .append(build.getStatus().startedAt)
          .append(" to ")
          .append(build.getStatus().finishedAt)
          .append(" |\n");
    }
    sb.append(
        "| Signed by | the build runner's SPIFFE identity (keyless; checked by every cluster) |\n");
    sb.append("| Target | environment `")
        .append(to)
        .append("`; production rebuilds the commit |\n\n");
    sb.append("### Health in ").append(from).append("\n\n");
    ReleaseBindingStatus st = source.getStatus();
    sb.append(Conditions.find(st.conditions, Conditions.READY).map(c -> c.getMessage()).orElse(""));
    sb.append("\n\n| Cluster | State |\n|---|---|\n");
    for (ReleaseBindingStatus.ClusterState c : st.clusters) {
      sb.append("| ").append(c.name).append(" | ").append(c.state).append(" |\n");
    }
    if (st.history != null) {
      st.history.stream()
          .filter(h -> r.getMetadata().getName().equals(h.release))
          .reduce((a, b) -> b)
          .ifPresent(h ->
              sb.append("\nRunning in ")
                  .append(from)
                  .append(" since ")
                  .append(h.since)
                  .append(".\n"));
    }
    sb.append(
        "\nApproving merges the release; production applies it in its next change window,"
            + " after rebuilding the commit.\n");
    return sb.toString();
  }
}
