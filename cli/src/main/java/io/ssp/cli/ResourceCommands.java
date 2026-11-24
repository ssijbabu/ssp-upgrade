package io.ssp.cli;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.modules.resources.api.Resource;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code kubectl ssp resources} (plan week 20): an application's resources, readiness and outputs.
 */
@Command(
    name = "resources",
    description = "An application's managed resources: type, environment, ready, outputs.")
public class ResourceCommands implements Callable<Integer> {

  @Inject KubernetesClient client;

  @Option(names = "--app", required = true, description = "Application.")
  String application;

  @Override
  public Integer call() {
    System.out.print(
        table(
            client.resources(Resource.class).inNamespace("app-" + application).list().getItems()));
    return 0;
  }

  static String table(List<Resource> resources) {
    List<List<String>> rows = new ArrayList<>();
    for (Resource r : resources) {
      boolean ready =
          r.getStatus() != null && Conditions.isTrue(r.getStatus().conditions, Conditions.READY);
      String message =
          r.getStatus() == null
              ? ""
              : Conditions.find(r.getStatus().conditions, Conditions.READY)
                  .map(c -> c.getMessage())
                  .orElse("");
      String outputs =
          r.getStatus() == null || r.getStatus().outputs == null
              ? ""
              : String.join(
                  ", ",
                  r.getStatus().outputs.entrySet().stream()
                      .map(e -> e.getKey() + "=" + e.getValue())
                      .toList());
      rows.add(
          List.of(
              r.getMetadata().getName(),
              r.getSpec().type,
              r.getSpec().environment,
              ready ? "True" : "False",
              ready ? outputs : message));
    }
    return Table.render(List.of("NAME", "TYPE", "ENV", "READY", "OUTPUTS / STATUS"), rows);
  }
}
