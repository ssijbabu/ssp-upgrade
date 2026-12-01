package io.ssp.cli;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.PromotionPath;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import jakarta.inject.Inject;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code kubectl ssp promote} and {@code kubectl ssp history} (plan week 9). */
public final class PromotionCommands {

  private PromotionCommands() {}

  /**
   * The binding of a component in an environment: by spec.component, or by its release's component.
   */
  static ReleaseBinding bindingOf(
      List<ReleaseBinding> bindings,
      List<ComponentRelease> releases,
      String component,
      String env) {
    for (ReleaseBinding b : bindings) {
      if (!env.equals(b.getSpec().environment)) {
        continue;
      }
      String rel =
          b.getStatus() != null && b.getStatus().release != null
              ? b.getStatus().release
              : b.getSpec().release;
      boolean mine =
          component.equals(b.getSpec().component)
              || releases.stream()
                  .anyMatch(r ->
                      r.getMetadata().getName().equals(rel)
                          && component.equals(r.getSpec().component));
      if (mine) {
        return b;
      }
    }
    return null;
  }

  private static final Pattern RELEASE = Pattern.compile("(?m)^(\\s+)release:\\s*\\S+\\s*$");
  private static final Pattern SPEC = Pattern.compile("(?m)^spec:\\s*$");

  /**
   * The target binding file pinned to {@code release}: a new file, or the existing one with only
   * {@code spec.release} changed (its overrides are kept).
   */
  static String pin(String existing, String component, String env, String release) {
    if (existing == null || existing.isBlank()) {
      return """
      # Promoted with kubectl ssp promote: %s runs the release that is healthy in the previous environment.
      apiVersion: ssp.io/v1alpha1
      kind: ReleaseBinding
      metadata:
        name: %s-%s
      spec:
        component: %s
        environment: %s
        release: %s
      """
          .formatted(env, component, env, component, env, release);
    }
    Matcher m = RELEASE.matcher(existing);
    if (m.find()) {
      return m.replaceFirst(Matcher.quoteReplacement(m.group(1) + "release: " + release));
    }
    Matcher spec = SPEC.matcher(existing);
    if (!spec.find()) {
      throw new IllegalArgumentException("the binding file has no top-level spec:");
    }
    return existing.substring(0, spec.end())
        + "\n  release: "
        + release
        + existing.substring(spec.end());
  }

  @Command(
      name = "promote",
      description = {
        "Promote a component: pin the release that is healthy in --from in the --to binding, as a",
        "pull request to the application's repository (your Git login on its host: gh, glab, az, or GITEA_TOKEN for Gitea)."
      })
  public static class Promote implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Component name.")
    String component;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Option(names = "--from", defaultValue = "dv", description = "Source environment (default dv).")
    String from;

    @Option(names = "--to", defaultValue = "te", description = "Target environment (default te).")
    String to;

    @Option(
        names = "--repo",
        defaultValue = ".",
        description = "Checkout of the application's repository.")
    Path repo;

    @Option(
        names = "--base",
        defaultValue = "main",
        description = "Branch to open the pull request against.")
    String base;

    @Option(names = "--no-push", description = "Commit on a local branch only.")
    boolean noPush;

    @Override
    public Integer call() throws Exception {
      String ns = "app-" + application;
      boolean allowed =
          client.resources(PromotionPath.class).list().getItems().stream()
              .anyMatch(p -> from.equals(p.getSpec().source) && p.getSpec().targets.contains(to));
      if (!allowed) {
        System.err.println("error: no PromotionPath from " + from + " to " + to);
        return 2;
      }
      List<ReleaseBinding> bindings =
          client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems();
      List<ComponentRelease> releases =
          client.resources(ComponentRelease.class).inNamespace(ns).list().getItems();
      ReleaseBinding source = bindingOf(bindings, releases, component, from);
      if (source == null || source.getStatus() == null || source.getStatus().release == null) {
        System.err.println("error: " + component + " does not run in " + from);
        return 2;
      }
      String release = source.getStatus().release;
      if (!Conditions.isTrue(source.getStatus().conditions, Conditions.READY)) {
        System.err.println(
            "error: release "
                + release
                + " is not healthy in "
                + from
                + ": "
                + Conditions.find(source.getStatus().conditions, Conditions.READY)
                    .map(c -> c.getMessage())
                    .orElse("no status"));
        return 2;
      }
      String file = "deploy/bindings/" + to + "/" + component + ".yaml";
      var result =
          GitRepo.on(repo, client)
              .proposeEdit(
                  file,
                  existing -> pin(existing, component, to, release),
                  "promote/" + component + "-" + to + "-" + release,
                  base,
                  "Promote " + component + " " + release + " to " + to,
                  "Promotes "
                      + component
                      + " to "
                      + to
                      + " with release "
                      + release
                      + ", which is Ready in "
                      + from
                      + ".",
                  !noPush);
      System.out.println(result);
      return 0;
    }
  }

  @Command(name = "history", description = "Which release each environment ran, and since when.")
  public static class History implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Component name.")
    String component;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Override
    public Integer call() {
      String ns = "app-" + application;
      System.out.print(
          history(
              component,
              client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems(),
              client.resources(ComponentRelease.class).inNamespace(ns).list().getItems()));
      return 0;
    }
  }

  /** Every release each of the component's bindings ran, newest first (tested on its own). */
  static String history(
      String component, List<ReleaseBinding> bindings, List<ComponentRelease> releases) {
    List<List<String>> rows = new ArrayList<>();
    for (ReleaseBinding b : bindings) {
      if (bindingOf(List.of(b), releases, component, b.getSpec().environment) == null
          || b.getStatus() == null
          || b.getStatus().history == null) {
        continue;
      }
      List<ReleaseBindingStatus.HistoryEntry> h = b.getStatus().history;
      for (int i = 0; i < h.size(); i++) {
        boolean current = i == h.size() - 1;
        rows.add(
            List.of(
                h.get(i).since,
                b.getSpec().environment,
                h.get(i).release,
                current
                    ? (b.getSpec().release == null ? "current (follows latest)" : "current")
                    : "",
                b.getMetadata().getName()));
      }
    }
    rows.sort(Comparator.comparing((List<String> r) -> r.get(0)).reversed());
    return Table.render(List.of("SINCE", "ENV", "RELEASE", "", "BINDING"), rows);
  }
}
