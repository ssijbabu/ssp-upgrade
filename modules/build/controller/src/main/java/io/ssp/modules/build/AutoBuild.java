package io.ssp.modules.build;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.scheduler.Scheduled;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildRunSpec;
import io.ssp.modules.build.api.BuildSpec;
import io.ssp.sdk.Extensions;
import java.util.List;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * Builds a component at the commit Flux has fetched for its application, once per commit (plan week
 * 10, moved out of core's component reconciler): a push becomes a BuildRun {@code
 * <component>-<commit>} for every component with a build section.
 */
public class AutoBuild {
  /** The last problem logged, so a failing job warns once per distinct problem. */
  private volatile String lastError;

  private static final Logger LOG = Logger.getLogger(AutoBuild.class);

  private final KubernetesClient client;

  public AutoBuild(KubernetesClient client) {
    this.client = client;
  }

  @Scheduled(every = "15s", delayed = "10s")
  void scan() {
    try {
      for (Component c : client.resources(Component.class).inAnyNamespace().list().getItems()) {
        if (c.getSpec() != null
            && c.getSpec().extensions != null
            && c.getSpec().extensions.containsKey(BuildSpec.SECTION)) {
          build(c);
        }
      }
    } catch (RuntimeException e) {
      if (!String.valueOf(e.getMessage()).equals(lastError)) {
        LOG.warnf("auto-build scan failed: %s", e.getMessage());
        lastError = String.valueOf(e.getMessage());
      }
    }
  }

  @SuppressWarnings("unchecked")
  void build(Component component) {
    String ns = component.getMetadata().getNamespace();
    GenericKubernetesResource source =
        client
            .genericKubernetesResources("source.toolkit.fluxcd.io/v1", "GitRepository")
            .inNamespace(ns)
            .withName("application")
            .get();
    if (source == null
        || !(source.getAdditionalProperties().get("status") instanceof Map<?, ?> st)
        || !(((Map<String, Object>) st).get("artifact") instanceof Map<?, ?> artifact)) {
      return;
    }
    String revision = String.valueOf(artifact.get("revision"));
    String sha =
        revision.contains(":") ? revision.substring(revision.lastIndexOf(':') + 1) : revision;
    if (!sha.matches("[0-9a-f]{7,40}") || sha.equals(BuildStatus.of(component).lastBuiltRevision)) {
      return;
    }
    String name = component.getMetadata().getName() + "-" + sha.substring(0, 7);
    if (client.resources(BuildRun.class).inNamespace(ns).withName(name).get() == null) {
      BuildRun run = new BuildRun();
      run.setMetadata(
          new ObjectMetaBuilder()
              .withName(name)
              .withNamespace(ns)
              .withLabels(Map.of(Constants.LABEL_COMPONENT, component.getMetadata().getName()))
              .build());
      BuildRunSpec spec = new BuildRunSpec();
      spec.component = component.getMetadata().getName();
      spec.revision = sha;
      run.setSpec(spec);
      client.resources(BuildRun.class).inNamespace(ns).resource(run).create();
      LOG.infof(
          "component %s/%s: build %s for commit %s",
          ns, component.getMetadata().getName(), name, sha);
    }
    BuildStatus.update(client, component, s -> s.lastBuiltRevision = sha);
  }

  static List<String> unused() {
    return List.of(Extensions.class.getName());
  }
}
