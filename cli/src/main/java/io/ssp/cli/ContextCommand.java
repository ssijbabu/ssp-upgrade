package io.ssp.cli;

import io.fabric8.kubernetes.api.model.NamedContext;
import io.fabric8.kubernetes.client.Config;
import java.util.ArrayList;
import java.util.List;
import picocli.CommandLine.Command;

/**
 * Shows the kubeconfig contexts and which one is current. SSP commands talk to the hub of the
 * current context: {@code np-hub} for non-production, {@code pr-hub} for production.
 */
@Command(
    name = "context",
    description = "Show the hub contexts in your kubeconfig and the current one.")
public class ContextCommand implements Runnable {

  @Override
  public void run() {
    Config config = Config.autoConfigure(null);
    String current =
        config.getCurrentContext() == null ? null : config.getCurrentContext().getName();
    List<List<String>> rows = new ArrayList<>();
    for (NamedContext c : config.getContexts()) {
      rows.add(
          List.of(
              c.getName().equals(current) ? "*" : "",
              c.getName(),
              c.getContext().getCluster(),
              hubHint(c.getName())));
    }
    System.out.print(Table.render(List.of("CURRENT", "NAME", "CLUSTER", "STACK"), rows));
  }

  /** Recognises the conventional hub context names. */
  static String hubHint(String contextName) {
    String n = contextName.toLowerCase();
    if (n.contains("np-hub")) {
      return "np";
    }
    if (n.contains("pr-hub")) {
      return "pr";
    }
    if (n.equals("kind-hub")) {
      return "local";
    }
    return "";
  }
}
