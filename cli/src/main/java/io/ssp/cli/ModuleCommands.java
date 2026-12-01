package io.ssp.cli;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import jakarta.inject.Inject;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code kubectl ssp module}: the modules of the current hub (ADR-012). Enabling, disabling and
 * upgrading change {@code modules/<name>.yaml} in a checkout of the platform repository and propose
 * the change, as cluster requests do; the module manager acts after the merge.
 */
@Command(
    name = "module",
    description = "Modules of the hub: list, get, enable, disable, upgrade.",
    subcommands = {
      ModuleCommands.ListModules.class,
      ModuleCommands.Get.class,
      ModuleCommands.Enable.class,
      ModuleCommands.Disable.class,
      ModuleCommands.Upgrade.class
    })
public class ModuleCommands {

  static List<GenericKubernetesResource> modules(KubernetesClient client) {
    return client.genericKubernetesResources("ssp.io/v1alpha1", "Module").list().getItems();
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> map(Object o) {
    return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  @Command(name = "list", description = "Enabled modules, their version and state.")
  public static class ListModules implements Callable<Integer> {
    @Inject KubernetesClient client;

    @Override
    public Integer call() {
      List<List<String>> rows = new ArrayList<>();
      for (GenericKubernetesResource m : modules(client)) {
        var spec = map(m.getAdditionalProperties().get("spec"));
        var status = map(m.getAdditionalProperties().get("status"));
        rows.add(
            List.of(
                m.getMetadata().getName(),
                String.valueOf(map(spec.get("source")).getOrDefault("version", "")),
                String.valueOf(spec.getOrDefault("enabled", true)),
                String.valueOf(status.getOrDefault("phase", "Pending"))));
      }
      System.out.print(Table.render(List.of("MODULE", "VERSION", "ENABLED", "PHASE"), rows));
      return 0;
    }
  }

  @Command(name = "get", description = "One module: version, state per plane, what uses it.")
  public static class Get implements Callable<Integer> {
    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Module name.")
    String name;

    @Override
    public Integer call() {
      GenericKubernetesResource m =
          client.genericKubernetesResources("ssp.io/v1alpha1", "Module").withName(name).get();
      if (m == null) {
        System.err.println("module " + name + " is not on this hub");
        return 3;
      }
      System.out.println(
          io.fabric8.kubernetes.client.utils.Serialization.asYaml(
              m.getAdditionalProperties().get("status")));
      return 0;
    }
  }

  abstract static class Change implements Callable<Integer> {
    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Module name.")
    String name;

    @Option(names = "--repo", required = true, description = "Checkout of the platform repository.")
    Path repo;

    @Option(names = "--base", defaultValue = "main", description = "Base branch.")
    String base;

    @Option(names = "--no-push", description = "Commit locally only.")
    boolean noPush;

    abstract String title();

    abstract String edit(String existing);

    @Override
    public Integer call() throws Exception {
      String path = "modules/" + name + ".yaml";
      String url =
          GitRepo.on(repo, client)
              .proposeEdit(
                  path,
                  existing -> {
                    if (existing == null) {
                      throw new IllegalArgumentException(path + " is not in " + repo);
                    }
                    return edit(existing);
                  },
                  "module/" + name + "-" + System.currentTimeMillis() / 1000,
                  base,
                  title(),
                  title() + " (kubectl ssp module). The module manager applies it after the merge.",
                  !noPush);
      System.out.println(
          url == null ? "committed on a branch; push it and open a pull request" : url);
      return 0;
    }
  }

  @Command(name = "enable", description = "Propose enabling a module.")
  public static class Enable extends Change {
    String title() {
      return "Enable module " + name;
    }

    String edit(String s) {
      return s.replaceFirst("(?m)^(\\s+enabled:\\s*).*$", "$1true");
    }
  }

  @Command(
      name = "disable",
      description = "Propose disabling a module (removal waits until nothing uses it).")
  public static class Disable extends Change {
    String title() {
      return "Disable module " + name;
    }

    String edit(String s) {
      return s.replaceFirst("(?m)^(\\s+enabled:\\s*).*$", "$1false");
    }
  }

  @Command(name = "upgrade", description = "Propose a new version of a module.")
  public static class Upgrade extends Change {
    @Option(names = "--version", required = true, description = "The new version.")
    String version;

    String title() {
      return "Upgrade module " + name + " to " + version;
    }

    String edit(String s) {
      return s.replaceFirst("(?m)^(\\s+version:\\s*).*$", "$1" + version);
    }
  }
}
