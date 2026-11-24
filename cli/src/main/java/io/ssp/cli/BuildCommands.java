package io.ssp.cli;

import io.ssp.modules.build.Builds;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildRunSpec;
import io.ssp.api.v1alpha1.Component;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code kubectl ssp build run|list|logs} (plan week 10). */
@Command(
    name = "build",
    description = "Build components.",
    subcommands = {
      BuildCommands.Run.class,
      BuildCommands.ListBuilds.class,
      BuildCommands.Logs.class
    })
public final class BuildCommands {

  @Command(
      name = "run",
      description = "Build a component at a commit (default: what Flux last fetched).")
  public static class Run implements Callable<Integer> {
    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Component name.")
    String component;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Option(
        names = "--revision",
        description = "Git commit (default: the commit Flux last fetched).")
    String revision;

    @Option(names = "--wait", description = "Wait until the build finishes.")
    boolean waitForIt;

    @Override
    @SuppressWarnings("unchecked")
    public Integer call() throws InterruptedException {
      String ns = "app-" + application;
      Component c = client.resources(Component.class).inNamespace(ns).withName(component).get();
      if (c == null || c.getSpec().build == null) {
        System.err.println("error: component " + component + " in " + ns + " has no spec.build");
        return 2;
      }
      if (revision == null) {
        var source =
            client
                .genericKubernetesResources("source.toolkit.fluxcd.io/v1", "GitRepository")
                .inNamespace(ns)
                .withName("application")
                .get();
        Object artifact =
            source == null
                ? null
                : ((Map<String, Object>)
                        source.getAdditionalProperties().getOrDefault("status", Map.of()))
                    .get("artifact");
        String rev = artifact instanceof Map<?, ?> a ? String.valueOf(a.get("revision")) : "";
        revision = rev.contains(":") ? rev.substring(rev.lastIndexOf(':') + 1) : rev;
      }
      if (!revision.matches("[0-9a-f]{7,40}")) {
        System.err.println("error: give --revision (a commit hash)");
        return 2;
      }
      BuildRun run = new BuildRun();
      run.setMetadata(
          new ObjectMetaBuilder()
              .withGenerateName(component + "-" + revision.substring(0, 7) + "-")
              .withNamespace(ns)
              .withLabels(Map.of("ssp.io/component", component))
              .build());
      BuildRunSpec spec = new BuildRunSpec();
      spec.component = component;
      spec.revision = revision;
      run.setSpec(spec);
      run = client.resources(BuildRun.class).inNamespace(ns).resource(run).create();
      System.out.println("BuildRun " + run.getMetadata().getName() + " started for " + revision);
      if (!waitForIt) {
        return 0;
      }
      Instant end = Instant.now().plus(Duration.ofMinutes(30));
      while (Instant.now().isBefore(end)) {
        BuildRun r =
            client
                .resources(BuildRun.class)
                .inNamespace(ns)
                .withName(run.getMetadata().getName())
                .get();
        String phase = r.getStatus() == null ? null : r.getStatus().phase;
        if ("Succeeded".equals(phase) || "Failed".equals(phase)) {
          System.out.println(
              phase
                  + ": "
                  + (r.getStatus().image != null
                      ? r.getStatus().image
                      : String.valueOf(r.getStatus().message)));
          return "Succeeded".equals(phase) ? 0 : 1;
        }
        Thread.sleep(5000);
      }
      System.err.println("still running after 30 minutes");
      return 1;
    }
  }

  @Command(name = "list", description = "Builds of a component, newest first.")
  public static class ListBuilds implements Callable<Integer> {
    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Component name.")
    String component;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Override
    public Integer call() {
      List<BuildRun> runs =
          client
              .resources(BuildRun.class)
              .inNamespace("app-" + application)
              .list()
              .getItems()
              .stream()
              .filter(r -> component.equals(r.getSpec().component))
              .sorted(
                  Comparator.comparing(
                          (BuildRun r) -> String.valueOf(r.getMetadata().getCreationTimestamp()))
                      .reversed())
              .toList();
      System.out.print(
          Table.render(
              List.of("NAME", "REVISION", "PHASE", "IMAGE", "AGE"),
              runs.stream()
                  .map(r ->
                      List.of(
                          r.getMetadata().getName(),
                          r.getSpec()
                              .revision
                              .substring(0, Math.min(12, r.getSpec().revision.length())),
                          r.getStatus() == null || r.getStatus().phase == null
                              ? ""
                              : r.getStatus().phase,
                          r.getStatus() == null || r.getStatus().image == null
                              ? ""
                              : r.getStatus().image,
                          ClusterCommand.age(r.getMetadata().getCreationTimestamp())))
                  .toList()));
      return 0;
    }
  }

  @Command(
      name = "logs",
      description = {
        "The logs of a build's workflow pods on the build cluster (non-production: read with the",
        "build cluster's Cluster API kubeconfig, which needs access to its namespace on the hub)."
      })
  public static class Logs implements Callable<Integer> {
    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "BuildRun name.")
    String name;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Override
    public Integer call() {
      BuildRun run =
          client.resources(BuildRun.class).inNamespace("app-" + application).withName(name).get();
      if (run == null || run.getStatus() == null || run.getStatus().cluster == null) {
        System.err.println("error: build " + name + " has not started on a build cluster");
        return 2;
      }
      String cluster = run.getStatus().cluster;
      var secret = client.secrets().inNamespace(cluster).withName(cluster + "-kubeconfig").get();
      if (secret == null) {
        System.err.println(
            "error: no access to the build cluster's kubeconfig ("
                + cluster
                + "/"
                + cluster
                + "-kubeconfig)");
        return 2;
      }
      String kubeconfig =
          new String(
              Base64.getDecoder().decode(secret.getData().get("value")), StandardCharsets.UTF_8);
      try (KubernetesClient build =
          new KubernetesClientBuilder().withConfig(Config.fromKubeconfig(kubeconfig)).build()) {
        List<Pod> pods =
            build
                .pods()
                .inNamespace("ssp-builds")
                .withLabel("workflows.argoproj.io/workflow", run.getStatus().workflow)
                .list()
                .getItems();
        if (pods.isEmpty()) {
          System.err.println("no pods (yet, or removed after a successful build)");
          return 1;
        }
        for (Pod p : pods) {
          for (var c : p.getSpec().getInitContainers()) {
            print(build, p, c.getName());
          }
          for (var c : p.getSpec().getContainers()) {
            print(build, p, c.getName());
          }
        }
      }
      return 0;
    }

    private static void print(KubernetesClient k, Pod p, String container) {
      System.out.println("==> " + p.getMetadata().getName() + "/" + container);
      try {
        System.out.print(
            k.pods()
                .inNamespace("ssp-builds")
                .withName(p.getMetadata().getName())
                .inContainer(container)
                .getLog());
      } catch (RuntimeException e) {
        System.out.println("(" + e.getMessage() + ")");
      }
    }
  }

  private BuildCommands() {}
}
