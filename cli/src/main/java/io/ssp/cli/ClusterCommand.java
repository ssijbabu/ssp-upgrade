package io.ssp.cli;

import io.fabric8.kubernetes.api.model.Condition;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.KubernetesClusterStatus;
import jakarta.inject.Inject;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(
    name = "cluster",
    description = "Request and inspect clusters.",
    subcommands = {
      ClusterCommand.List.class,
      ClusterCommand.Get.class,
      ClusterCommand.Create.class,
      ClusterCommand.Scale.class,
      ClusterCommand.Upgrade.class
    })
public class ClusterCommand {

  @Command(name = "list", description = "List cluster requests on the current hub.")
  public static class List implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Override
    public Integer call() {
      var clusters = new ArrayList<>(client.resources(KubernetesCluster.class).list().getItems());
      clusters.sort(Comparator.comparing(c -> c.getMetadata().getName()));
      java.util.List<java.util.List<String>> rows = new ArrayList<>();
      for (KubernetesCluster c : clusters) {
        KubernetesClusterStatus s = c.getStatus();
        rows.add(
            java.util.List.of(
                c.getMetadata().getName(),
                c.getSpec().getTeam(),
                c.getSpec().getEnvironment(),
                c.getSpec().getType(),
                c.getSpec().getVersion(),
                s == null || s.getPhase() == null ? "" : s.getPhase().name(),
                age(c.getMetadata().getCreationTimestamp())));
      }
      System.out.print(
          Table.render(
              java.util.List.of("NAME", "TEAM", "ENV", "TYPE", "VERSION", "PHASE", "AGE"), rows));
      return 0;
    }
  }

  @Command(name = "get", description = "Show one cluster: phase, nodes and conditions.")
  public static class Get implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Cluster name, for example payments-dv.")
    String name;

    @Override
    public Integer call() {
      KubernetesCluster c = client.resources(KubernetesCluster.class).withName(name).get();
      if (c == null) {
        System.err.println("cluster " + name + " not found");
        return 1;
      }
      System.out.print(describe(c));
      return 0;
    }
  }

  @Command(
      name = "create",
      description = {
        "Write a cluster request to the stack's folder of a fleet repository checkout and open a"
            + " pull request.",
        "The request takes effect when the pull request is merged and Flux applies it."
      })
  public static class Create implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Option(
        names = "--type",
        required = true,
        description = "ClusterType, for example local-small.")
    String type;

    @Option(
        names = "--team",
        required = true,
        description = "Owning team, \"shared\" or \"platform\".")
    String team;

    @Option(names = "--env", required = true, description = "Environment, for example dv.")
    String environment;

    @Option(names = "--name", description = "Cluster name. Default: <team>-<env>.")
    String name;

    @Option(
        names = "--stack",
        defaultValue = "np",
        description = "np or pr. Default: ${DEFAULT-VALUE}.")
    String stack;

    @Option(
        names = "--size",
        defaultValue = "small",
        description = "Size from the type. Default: ${DEFAULT-VALUE}.")
    String size;

    @Option(names = "--version", description = "Kubernetes version. Default: the type's newest.")
    String version;

    @Option(
        names = "--repo",
        defaultValue = ".",
        description = "Checkout of the fleet repository. Default: current directory.")
    Path repo;

    @Option(
        names = "--base",
        defaultValue = "main",
        description = "Branch to open the pull request against.")
    String base;

    @Option(names = "--no-push", description = "Commit on a local branch only.")
    boolean noPush;

    @Option(names = "--dry-run", description = "Print the request and change nothing.")
    boolean dryRun;

    @Override
    public Integer call() throws Exception {
      String clusterName = name != null ? name : team + "-" + environment;
      String clusterVersion = version;
      ClusterType clusterType = lookupType();
      if (clusterType != null) {
        var problems =
            ClusterRequestFile.checkAgainstType(clusterType, environment, stack, size, version);
        if (!problems.isEmpty()) {
          problems.forEach(p -> System.err.println("error: " + p));
          return 2;
        }
        if (clusterVersion == null) {
          clusterVersion = ClusterRequestFile.newestVersion(clusterType);
        }
      }
      if (clusterVersion == null) {
        System.err.println(
            "error: --version is required when the hub cannot be reached to read the type");
        return 2;
      }

      String yaml =
          ClusterRequestFile.render(
              clusterName, type, team, environment, stack, size, clusterVersion);
      if (dryRun) {
        System.out.print(yaml);
        return 0;
      }
      var git = GitRepo.on(repo, client);
      var result =
          git.proposeFile(
              stack + "/clusters/" + clusterName + ".yaml",
              yaml,
              "cluster/" + clusterName,
              base,
              "Request cluster " + clusterName,
              "Requests a "
                  + type
                  + " cluster for team "
                  + team
                  + " in "
                  + environment
                  + " ("
                  + clusterVersion
                  + ").",
              !noPush);
      System.out.println(result);
      return 0;
    }

    private ClusterType lookupType() {
      try {
        ClusterType t = client.resources(ClusterType.class).withName(type).get();
        if (t == null) {
          System.err.println(
              "warning: cluster type " + type + " not found on the current hub; skipping checks");
        }
        return t;
      } catch (KubernetesClientException e) {
        System.err.println(
            "warning: cannot reach the hub (" + e.getMessage() + "); skipping checks");
        return null;
      }
    }
  }

  /**
   * Shared by scale and upgrade: change one field of an existing request through a pull request.
   */
  abstract static class Change implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Cluster name, for example payments-dv.")
    String name;

    @Option(names = "--repo", defaultValue = ".", description = "Checkout of the fleet repository.")
    Path repo;

    @Option(
        names = "--stack",
        description = "The cluster's stack (its folder in fleet): np or pr. Default: the hub's.")
    String stack;

    @Option(
        names = "--base",
        defaultValue = "main",
        description = "Branch to open the pull request against.")
    String base;

    @Option(names = "--no-push", description = "Commit on a local branch only.")
    boolean noPush;

    abstract String size();

    abstract String version();

    abstract String verb();

    @Override
    public Integer call() throws Exception {
      KubernetesCluster current = lookup();
      if (current != null) {
        ClusterType type =
            client.resources(ClusterType.class).withName(current.getSpec().getType()).get();
        if (type != null) {
          var problems =
              ClusterRequestFile.checkAgainstType(
                  type,
                  current.getSpec().getEnvironment(),
                  current.getSpec().getStack(),
                  size() != null ? size() : current.getSpec().getSize(),
                  version());
          if (!problems.isEmpty()) {
            problems.forEach(p -> System.err.println("error: " + p));
            return 2;
          }
        }
      }
      String change = size() != null ? "size " + size() : "version " + version();
      String folder =
          stack != null
              ? stack
              : current != null && current.getSpec().getStack() != null
                  ? current.getSpec().getStack()
                  : "np";
      var result =
          GitRepo.on(repo, client)
              .proposeEdit(
                  folder + "/clusters/" + name + ".yaml",
                  existing -> ClusterRequestFile.change(existing, size(), version()),
                  "cluster/" + name + "-" + verb(),
                  base,
                  capitalize(verb()) + " cluster " + name + " to " + change,
                  "Changes cluster " + name + " to " + change + ".",
                  !noPush);
      System.out.println(result);
      return 0;
    }

    private KubernetesCluster lookup() {
      try {
        return client.resources(KubernetesCluster.class).withName(name).get();
      } catch (KubernetesClientException e) {
        System.err.println("warning: cannot reach the hub; skipping checks");
        return null;
      }
    }

    private static String capitalize(String s) {
      return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
  }

  @Command(name = "scale", description = "Change a cluster's size through a pull request.")
  public static class Scale extends Change {

    @Option(names = "--size", required = true, description = "A size the cluster's type defines.")
    String size;

    @Override
    String size() {
      return size;
    }

    @Override
    String version() {
      return null;
    }

    @Override
    String verb() {
      return "scale";
    }
  }

  @Command(
      name = "upgrade",
      description =
          "Change a cluster's Kubernetes version through a pull request. Versions only go up.")
  public static class Upgrade extends Change {

    @Option(
        names = "--version",
        required = true,
        description = "A version the cluster's type allows.")
    String version;

    @Override
    String size() {
      return null;
    }

    @Override
    String version() {
      return version;
    }

    @Override
    String verb() {
      return "upgrade";
    }
  }

  static String describe(KubernetesCluster c) {
    StringBuilder out = new StringBuilder();
    KubernetesClusterStatus s = c.getStatus();
    line(out, "Name", c.getMetadata().getName());
    line(out, "Type", c.getSpec().getType());
    line(out, "Team", c.getSpec().getTeam());
    line(
        out,
        "Environment",
        c.getSpec().getEnvironment() + " (stack " + c.getSpec().getStack() + ")");
    line(out, "Size", c.getSpec().getSize());
    line(
        out,
        "Version",
        c.getSpec().getVersion()
            + (s != null
                    && s.getKubernetesVersion() != null
                    && !s.getKubernetesVersion().equals(c.getSpec().getVersion())
                ? " (running " + s.getKubernetesVersion() + ")"
                : ""));
    if (s != null) {
      line(out, "Phase", s.getPhase() == null ? "" : s.getPhase().name());
      line(out, "Message", s.getMessage());
      if (s.getClusterRef() != null) {
        line(out, "Cluster API", s.getClusterRef().toString());
      }
      if (s.getControlPlane() != null) {
        line(
            out,
            "Control plane",
            s.getControlPlane().getReady() + "/" + s.getControlPlane().getDesired() + " ready");
      }
      if (s.getWorkers() != null) {
        line(
            out,
            "Workers",
            s.getWorkers().getReady() + "/" + s.getWorkers().getDesired() + " ready");
      }
      if (s.getConditions() != null && !s.getConditions().isEmpty()) {
        out.append("Conditions:\n");
        java.util.List<java.util.List<String>> rows = new ArrayList<>();
        for (Condition cond : s.getConditions()) {
          rows.add(
              java.util.List.of(
                  cond.getType(), cond.getStatus(), nz(cond.getReason()), nz(cond.getMessage())));
        }
        Table.render(java.util.List.of("TYPE", "STATUS", "REASON", "MESSAGE"), rows)
            .lines()
            .forEach(l -> out.append("  ").append(l).append('\n'));
      }
    }
    return out.toString();
  }

  private static void line(StringBuilder out, String key, String value) {
    out.append(String.format("%-14s %s%n", key + ":", value == null ? "" : value));
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }

  static String age(String timestamp) {
    if (timestamp == null) {
      return "";
    }
    Duration d = Duration.between(Instant.parse(timestamp), Instant.now());
    if (d.toDays() > 0) {
      return d.toDays() + "d";
    }
    if (d.toHours() > 0) {
      return d.toHours() + "h";
    }
    if (d.toMinutes() > 0) {
      return d.toMinutes() + "m";
    }
    return Math.max(0, d.toSeconds()) + "s";
  }
}
