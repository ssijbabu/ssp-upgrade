package io.ssp.cli;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code kubectl ssp deps} (plan week 19): what a component calls, per environment, and whether it
 * resolved.
 */
@Command(
    name = "deps",
    description = "A component's dependencies per environment: resolved, pending or refused.")
public class DependencyCommands implements Callable<Integer> {

  @Inject KubernetesClient client;

  @Parameters(index = "0", description = "Component name.")
  String component;

  @Option(names = "--app", required = true, description = "Application.")
  String application;

  @Override
  public Integer call() {
    String ns = "app-" + application;
    System.out.print(
        table(
            component,
            client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems(),
            client.resources(ComponentRelease.class).inNamespace(ns).list().getItems()));
    return 0;
  }

  static String table(
      String component, List<ReleaseBinding> bindings, List<ComponentRelease> releases) {
    List<List<String>> rows = new ArrayList<>();
    for (ReleaseBinding b : bindings) {
      if (PromotionCommands.bindingOf(List.of(b), releases, component, b.getSpec().environment)
              == null
          || b.getStatus() == null
          || b.getStatus().connections == null) {
        continue;
      }
      for (ReleaseBindingStatus.Connection c : b.getStatus().connections) {
        rows.add(
            List.of(
                b.getSpec().environment,
                c.application + "/" + c.component + ":" + c.endpoint,
                c.state,
                c.envName == null ? "" : c.envName,
                c.url != null ? c.url : c.message == null ? "" : c.message));
      }
    }
    return Table.render(List.of("ENV", "CALLS", "STATE", "VARIABLE", "ADDRESS / REASON"), rows);
  }
}
