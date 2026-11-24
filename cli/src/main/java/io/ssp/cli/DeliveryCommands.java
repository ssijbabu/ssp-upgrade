package io.ssp.cli;

import io.fabric8.kubernetes.api.model.Condition;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code kubectl ssp status <component>} and {@code kubectl ssp tree <binding>} (plan week 7). */
public final class DeliveryCommands {

  static final ResourceDefinitionContext WORKS =
      new ResourceDefinitionContext.Builder()
          .withGroup("work.open-cluster-management.io")
          .withVersion("v1")
          .withKind("ManifestWork")
          .withPlural("manifestworks")
          .withNamespaced(true)
          .build();

  private DeliveryCommands() {}

  static String condition(List<Condition> conditions, String type) {
    return conditions == null
        ? ""
        : conditions.stream()
            .filter(c -> type.equals(c.getType()))
            .map(Condition::getStatus)
            .findFirst()
            .orElse("");
  }

  @Command(name = "status", description = "A component: its releases, bindings and where they run.")
  public static class Status implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Component name.")
    String name;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Override
    public Integer call() {
      String ns = "app-" + application;
      Component c = client.resources(Component.class).inNamespace(ns).withName(name).get();
      if (c == null) {
        System.err.println("component " + name + " not found in " + ns);
        return 1;
      }
      System.out.print(
          describe(
              c,
              client
                  .resources(ComponentRelease.class)
                  .inNamespace(ns)
                  .withLabel("ssp.io/component", name)
                  .list()
                  .getItems(),
              client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems()));
      return 0;
    }
  }

  /** The status text, from hub objects (tested on its own). */
  static String describe(
      Component c, List<ComponentRelease> releases, List<ReleaseBinding> allBindings) {
    StringBuilder b = new StringBuilder();
    String latest = c.getStatus() == null ? null : c.getStatus().latestRelease;
    b.append("Component:   ")
        .append(c.getMetadata().getName())
        .append(" (")
        .append(c.getMetadata().getNamespace())
        .append(")\n");
    b.append("Type:        ").append(c.getSpec().type).append('\n');
    b.append("Traits:      ")
        .append(
            c.getSpec().traits == null || c.getSpec().traits.isEmpty()
                ? "none"
                : String.join(", ", c.getSpec().traits.stream().map(t -> t.instance()).toList()))
        .append('\n');
    b.append("Released:    ")
        .append(condition(c.getStatus() == null ? null : c.getStatus().conditions, "Released"));
    if (c.getStatus() != null) {
      c.getStatus().conditions.stream()
          .filter(x -> "Released".equals(x.getType()))
          .findFirst()
          .ifPresent(x -> b.append(" (").append(x.getMessage()).append(')'));
    }
    b.append("\n\nReleases:\n");
    List<ComponentRelease> sorted = new ArrayList<>(releases);
    sorted.sort(
        Comparator.comparing(
                (ComponentRelease r) -> String.valueOf(r.getMetadata().getCreationTimestamp()))
            .reversed());
    List<List<String>> rows = new ArrayList<>();
    for (ComponentRelease r : sorted) {
      rows.add(
          List.of(
              (r.getMetadata().getName().equals(latest) ? "* " : "  ") + r.getMetadata().getName(),
              r.getSpec().workload == null || r.getSpec().workload.container == null
                  ? ""
                  : r.getSpec().workload.container.image,
              r.getSpec().sourceCommit == null ? "" : r.getSpec().sourceCommit,
              ClusterCommand.age(r.getMetadata().getCreationTimestamp())));
    }
    b.append(Table.render(List.of("  NAME", "IMAGE", "COMMIT", "AGE"), rows));
    b.append("\nBindings:\n");
    List<List<String>> bindingRows = new ArrayList<>();
    List<List<String>> clusterRows = new ArrayList<>();
    for (ReleaseBinding rb : allBindings) {
      ReleaseBindingStatus st = rb.getStatus();
      String rel = st == null ? null : st.release;
      boolean mine =
          c.getMetadata().getName().equals(rb.getSpec().component)
              || (rel != null
                  && releases.stream().anyMatch(r -> r.getMetadata().getName().equals(rel)));
      if (!mine) {
        continue;
      }
      bindingRows.add(
          List.of(
              "  " + rb.getMetadata().getName(),
              rb.getSpec().environment,
              rel == null ? "" : rel + (rb.getSpec().release == null ? " (latest)" : ""),
              rb.getSpec().state,
              condition(st == null ? null : st.conditions, "Ready")));
      if (st != null && st.clusters != null) {
        for (ReleaseBindingStatus.ClusterState cs : st.clusters) {
          clusterRows.add(
              List.of(
                  "  " + rb.getMetadata().getName(),
                  cs.name,
                  cs.state == null ? "" : cs.state,
                  cs.message == null ? "" : cs.message));
        }
      }
    }
    b.append(Table.render(List.of("  NAME", "ENV", "RELEASE", "STATE", "READY"), bindingRows));
    b.append("\nClusters:\n");
    b.append(Table.render(List.of("  BINDING", "CLUSTER", "STATE", "DETAIL"), clusterRows));
    return b.toString();
  }

  @Command(
      name = "tree",
      description = "A release binding's rendered objects, per cluster, with their state.")
  public static class Tree implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "ReleaseBinding name.")
    String name;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Override
    public Integer call() {
      String ns = "app-" + application;
      ReleaseBinding rb =
          client.resources(ReleaseBinding.class).inNamespace(ns).withName(name).get();
      if (rb == null) {
        System.err.println("release binding " + name + " not found in " + ns);
        return 1;
      }
      String mwrs = rb.getStatus() == null ? null : rb.getStatus().manifestWorkReplicaSet;
      List<GenericKubernetesResource> works =
          mwrs == null
              ? List.of()
              : client
                  .genericKubernetesResources(WORKS)
                  .inAnyNamespace()
                  .withLabel(
                      "work.open-cluster-management.io/manifestworkreplicaset", ns + "." + mwrs)
                  .list()
                  .getItems();
      System.out.print(tree(rb, works));
      return 0;
    }
  }

  /** The tree text (tested on its own). */
  @SuppressWarnings("unchecked")
  static String tree(ReleaseBinding rb, List<GenericKubernetesResource> works) {
    StringBuilder b = new StringBuilder();
    var s = rb.getStatus();
    b.append(rb.getMetadata().getName())
        .append("  env=")
        .append(rb.getSpec().environment)
        .append(" release=")
        .append(s == null || s.release == null ? "?" : s.release)
        .append(" ready=")
        .append(condition(s == null ? null : s.conditions, "Ready"))
        .append('\n');
    if (s != null && s.placement != null) {
      b.append("├─ Placement ").append(s.placement).append('\n');
      b.append("└─ ManifestWorkReplicaSet ")
          .append(s.manifestWorkReplicaSet)
          .append(works.isEmpty() ? " (no clusters selected)" : "")
          .append('\n');
    }
    List<GenericKubernetesResource> sorted = new ArrayList<>(works);
    sorted.sort(Comparator.comparing(w -> w.getMetadata().getNamespace()));
    for (int i = 0; i < sorted.size(); i++) {
      GenericKubernetesResource w = sorted.get(i);
      boolean lastCluster = i == sorted.size() - 1;
      Map<String, Object> st =
          (Map<String, Object>) w.getAdditionalProperties().getOrDefault("status", Map.of());
      b.append("   ")
          .append(lastCluster ? "└─ " : "├─ ")
          .append("cluster ")
          .append(w.getMetadata().getNamespace())
          .append("  (ManifestWork ")
          .append(w.getMetadata().getName())
          .append(')')
          .append('\n');
      List<Object> manifests =
          (List<Object>)
              ((Map<String, Object>) st.getOrDefault("resourceStatus", Map.of()))
                  .getOrDefault("manifests", List.of());
      if (manifests.isEmpty()) {
        // Before the agent reports: list what was sent.
        Map<String, Object> spec =
            (Map<String, Object>) w.getAdditionalProperties().getOrDefault("spec", Map.of());
        manifests = new ArrayList<>();
        for (Object o :
            (List<Object>)
                ((Map<String, Object>) spec.getOrDefault("workload", Map.of()))
                    .getOrDefault("manifests", List.of())) {
          Map<String, Object> m = (Map<String, Object>) o;
          Map<String, Object> md = (Map<String, Object>) m.getOrDefault("metadata", Map.of());
          manifests.add(
              Map.of(
                  "resourceMeta",
                  Map.of("kind", m.get("kind"), "name", md.get("name")),
                  "conditions",
                  List.of()));
        }
      }
      for (int j = 0; j < manifests.size(); j++) {
        Map<String, Object> m = (Map<String, Object>) manifests.get(j);
        Map<String, Object> meta = (Map<String, Object>) m.get("resourceMeta");
        StringBuilder state = new StringBuilder();
        for (Object co : (List<Object>) m.getOrDefault("conditions", List.of())) {
          Map<String, Object> c = (Map<String, Object>) co;
          if ("Applied".equals(c.get("type")) || "Available".equals(c.get("type"))) {
            state.append(' ').append(c.get("type")).append('=').append(c.get("status"));
          }
        }
        b.append("   ")
            .append(lastCluster ? "   " : "│  ")
            .append(j == manifests.size() - 1 ? "└─ " : "├─ ")
            .append(meta.get("kind"))
            .append(' ')
            .append(meta.get("name"))
            .append(state.isEmpty() ? " (not reported yet)" : state.toString())
            .append('\n');
      }
    }
    return b.toString();
  }
}
