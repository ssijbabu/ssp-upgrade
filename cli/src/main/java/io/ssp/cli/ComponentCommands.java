package io.ssp.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ClusterTrait;
import io.ssp.api.v1alpha1.ClusterTraitSpec;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.Workload;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import io.ssp.template.TemplateException;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code kubectl ssp scaffold component} and {@code kubectl ssp render}. */
public final class ComponentCommands {

  static final ObjectMapper YAML =
      new ObjectMapper(
          new YAMLFactory()
              .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
              .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES));

  private ComponentCommands() {}

  @Command(
      name = "scaffold",
      description = "Write starting YAML from what the platform publishes.",
      subcommands = Scaffold.Cmd.class)
  public static class ScaffoldCommand {}

  /** Reads the traits a component uses from the hub. */
  static Map<String, ClusterTraitSpec> traits(KubernetesClient client, List<String> names) {
    Map<String, ClusterTraitSpec> out = new LinkedHashMap<>();
    for (String t : names) {
      ClusterTrait trait = client.resources(ClusterTrait.class).withName(t).get();
      if (trait == null) {
        throw new IllegalArgumentException("ClusterTrait " + t + " not found on the hub");
      }
      out.put(t, trait.getSpec());
    }
    return out;
  }

  @Command(
      name = "render",
      description = {
        "Render a component for an environment, exactly as SSP will deliver it.",
        "Reads the component and its workload from the hub (or from -f), the component type and traits",
        "from the hub, and per-environment overrides from a release binding (--binding)."
      })
  public static class Render implements Callable<Integer> {

    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Component name.")
    String name;

    @Option(names = "--env", required = true, description = "Environment, for example dv.")
    String environment;

    @Option(
        names = "--app",
        description = "Application (namespace app-<application>). Not needed with -f.")
    String application;

    @Option(
        names = {"-f", "--file"},
        description = "YAML file with the Component and its Workload, instead of the hub.")
    Path file;

    @Option(
        names = "--binding",
        description = "ReleaseBinding whose overrides to use (in app-<application>).")
    String binding;

    @Override
    public Integer call() throws IOException {
      Component component;
      Workload workload = null;
      if (file != null) {
        component = null;
        for (JsonNode doc :
            YAML.readValues(YAML.createParser(Files.readString(file)), JsonNode.class).readAll()) {
          String kind = doc.path("kind").asText();
          if ("Component".equals(kind) && name.equals(doc.at("/metadata/name").asText())) {
            component = YAML.convertValue(doc, Component.class);
          } else if ("Workload".equals(kind) && name.equals(doc.at("/spec/component").asText())) {
            workload = YAML.convertValue(doc, Workload.class);
          }
        }
        if (component == null) {
          System.err.println("no Component " + name + " in " + file);
          return 1;
        }
        String ns = component.getMetadata().getNamespace();
        if (application == null && ns != null && ns.startsWith("app-")) {
          application = ns.substring(4);
        }
      } else {
        if (application == null) {
          System.err.println("--app is required without -f");
          return 2;
        }
        String ns = "app-" + application;
        component = client.resources(Component.class).inNamespace(ns).withName(name).get();
        if (component == null) {
          System.err.println("component " + name + " not found in " + ns);
          return 1;
        }
        workload =
            client.resources(Workload.class).inNamespace(ns).list().getItems().stream()
                .filter(w -> name.equals(w.getSpec().component))
                .findFirst()
                .orElse(null);
      }
      if (application == null) {
        System.err.println(
            "--app is required: the file's Component has no app-<application> namespace");
        return 2;
      }
      ClusterComponentType type =
          client.resources(ClusterComponentType.class).withName(component.getSpec().type).get();
      if (type == null) {
        System.err.println(
            "ClusterComponentType " + component.getSpec().type + " not found on the hub");
        return 1;
      }
      List<String> traitNames = new java.util.ArrayList<>();
      if (type.getSpec().traits != null) {
        type.getSpec().traits.forEach(t -> traitNames.add(t.name));
      }
      component.getSpec().traits.forEach(t -> traitNames.add(t.name));
      Environment env = client.resources(Environment.class).withName(environment).get();
      ReleaseBinding rb =
          binding == null
              ? null
              : client
                  .resources(ReleaseBinding.class)
                  .inNamespace("app-" + application)
                  .withName(binding)
                  .get();
      if (binding != null && rb == null) {
        System.err.println("release binding " + binding + " not found in app-" + application);
        return 1;
      }
      try {
        Budget budget = Budget.defaults();
        long start = System.nanoTime();
        List<ObjectNode> out =
            new ComponentRenderer()
                .render(
                    new ComponentRenderer.Input(
                        application,
                        name,
                        environment,
                        component.getSpec().type,
                        type.getSpec(),
                        traits(client, traitNames.stream().distinct().toList()),
                        component.getSpec().parameters,
                        component.getSpec().traits,
                        workload == null ? null : workload.getSpec(),
                        env == null ? null : env.getSpec().gateway,
                        rb == null ? null : rb.getSpec().overrides),
                    budget);
        for (ObjectNode o : out) {
          System.out.print("---\n" + YAML.writeValueAsString(o));
        }
        System.err.printf(
            "# %d objects, cost %d, %.1f ms%s%n",
            out.size(),
            budget.spent(),
            (System.nanoTime() - start) / 1e6,
            env == null ? " (environment " + environment + " not found: no gateway)" : "");
        return 0;
      } catch (TemplateException | IllegalArgumentException e) {
        System.err.println("cannot render: " + e.getMessage());
        return 1;
      }
    }
  }
}
