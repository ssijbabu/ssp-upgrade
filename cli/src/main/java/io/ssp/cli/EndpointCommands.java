package io.ssp.cli;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code kubectl ssp endpoints} (plan week 17): where a component can be reached, per environment.
 */
@Command(
    name = "endpoints",
    description = "A component's endpoints and their addresses per environment.")
public class EndpointCommands implements Callable<Integer> {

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
          || b.getStatus().endpoints == null) {
        continue;
      }
      for (ReleaseBindingStatus.EndpointAddress a : b.getStatus().endpoints) {
        rows.add(
            List.of(
                b.getSpec().environment,
                a.name,
                a.type == null ? "" : a.type,
                a.visibility,
                a.url));
      }
    }
    rows.sort(
        Comparator.comparing((List<String> r) -> r.get(0))
            .thenComparing(r -> r.get(1))
            .thenComparing(r -> r.get(3)));
    return Table.render(List.of("ENV", "ENDPOINT", "TYPE", "VISIBILITY", "URL"), rows);
  }
}
