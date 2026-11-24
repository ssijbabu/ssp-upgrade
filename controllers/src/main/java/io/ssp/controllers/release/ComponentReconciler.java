package io.ssp.controllers.release;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.javaoperatorsdk.operator.api.config.informer.InformerEventSourceConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.EventSourceContext;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.processing.event.ResourceID;
import io.javaoperatorsdk.operator.processing.event.source.EventSource;
import io.javaoperatorsdk.operator.processing.event.source.informer.InformerEventSource;
import io.quarkiverse.operatorsdk.annotations.RBACRule;
import io.ssp.api.v1alpha1.BuildRun;
import io.ssp.api.v1alpha1.BuildRunSpec;
import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ClusterTrait;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ComponentStatus;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.Workload;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import io.ssp.template.TemplateException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jboss.logging.Logger;

/**
 * Creates a {@link ComponentRelease} whenever a {@link Component} or its {@link Workload} changes
 * (plan week 7). The release is only created when it renders (with defaults), so a binding can
 * always use it. Existing releases are never changed.
 */
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = "clusterendpointtypes",
    verbs = {"get", "list", "watch"})
@ControllerConfiguration(name = "component")
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = {"workloads", "clustercomponenttypes", "clustertraits"},
    verbs = {"get", "list", "watch"})
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = "buildruns",
    verbs = {"get", "list", "watch", "create"})
@RBACRule(
    apiGroups = "source.toolkit.fluxcd.io",
    resources = "gitrepositories",
    verbs = {"get", "list", "watch"})
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = "componentreleases",
    verbs = {"get", "list", "watch", "create", "delete"})
// Hardening (plan week 14): failed reconciles back off from 2 s to 5 min; one object reconciles at
// most 10 times in 10 s, so a flapping dependency cannot load the hub.
@io.javaoperatorsdk.operator.processing.retry.GradualRetry(
    maxAttempts = 50,
    initialInterval = 2000,
    intervalMultiplier = 2.0,
    maxInterval = 300000)
@io.javaoperatorsdk.operator.processing.event.rate.RateLimited(
    maxReconciliations = 10,
    within = 10,
    unit = java.util.concurrent.TimeUnit.SECONDS)
public class ComponentReconciler implements Reconciler<Component> {

  private static final Logger LOG = Logger.getLogger(ComponentReconciler.class);

  private final KubernetesClient client;
  private final ComponentRenderer renderer = new ComponentRenderer();

  public ComponentReconciler(KubernetesClient client) {
    this.client = client;
  }

  /** A workload change reconciles its component (same namespace, spec.component). */
  @Override
  public List<EventSource<?, Component>> prepareEventSources(
      EventSourceContext<Component> context) {
    var workloads =
        InformerEventSourceConfiguration.from(Workload.class, Component.class)
            .withName("workloads")
            .withSecondaryToPrimaryMapper((Workload w) ->
                w.getSpec() == null || w.getSpec().component == null
                    ? Set.of()
                    : Set.of(new ResourceID(w.getSpec().component, w.getMetadata().getNamespace())))
            .build();
    // A new commit in the application's repository builds components with spec.build.
    var sources =
        InformerEventSourceConfiguration.from(
                new io.javaoperatorsdk.operator.processing.GroupVersionKind(
                    "source.toolkit.fluxcd.io", "v1", "GitRepository"),
                Component.class)
            .withName("application-sources")
            .withLabelSelector(Constants.LABEL_APPLICATION)
            .withSecondaryToPrimaryMapper(
                (io.fabric8.kubernetes.api.model.GenericKubernetesResource r) ->
                    Set.copyOf(
                        context
                            .getPrimaryCache()
                            .list(r.getMetadata().getNamespace())
                            .map(ResourceID::fromResource)
                            .toList()))
            .build();
    return List.of(
        new InformerEventSource<>(workloads, context), new InformerEventSource<>(sources, context));
  }

  @Override
  public UpdateControl<Component> reconcile(Component component, Context<Component> context) {
    ComponentStatus status =
        component.getStatus() == null ? new ComponentStatus() : component.getStatus();
    component.setStatus(status);
    status.observedGeneration = component.getMetadata().getGeneration();
    String ns = component.getMetadata().getNamespace();
    String name = component.getMetadata().getName();

    if (Boolean.FALSE.equals(component.getSpec().autoRelease)) {
      set(component, Conditions.RELEASED, Conditions.TRUE, "Manual", "autoRelease is off");
      return UpdateControl.patchStatus(component);
    }
    autoBuild(component);
    Workload workload =
        client.resources(Workload.class).inNamespace(ns).list().getItems().stream()
            .filter(w -> name.equals(w.getSpec().component))
            .findFirst()
            .orElse(null);
    if (workload == null) {
      return waiting(component, "WorkloadMissing", "no Workload with spec.component " + name);
    }
    if (workload.getSpec().container == null || workload.getSpec().container.image == null) {
      return waiting(
          component,
          "WaitingForBuild",
          component.getSpec().build == null
              ? "the Workload has no image (set one, or add spec.build to the component)"
              : "the Workload has no image yet: waiting for the first build");
    }
    ClusterComponentType type =
        client.resources(ClusterComponentType.class).withName(component.getSpec().type).get();
    if (type == null) {
      return waiting(
          component,
          "TypeNotFound",
          "ClusterComponentType " + component.getSpec().type + " not found");
    }
    Map<String, ClusterTrait> traits = new LinkedHashMap<>();
    for (String t : Releases.traitNames(type.getSpec(), component)) {
      ClusterTrait trait = client.resources(ClusterTrait.class).withName(t).get();
      if (trait == null) {
        return waiting(component, "TraitNotFound", "ClusterTrait " + t + " not found");
      }
      traits.put(t, trait);
    }
    Map<String, io.ssp.api.v1alpha1.ClusterEndpointType> endpointTypes = new LinkedHashMap<>();
    for (io.ssp.api.v1alpha1.ClusterEndpointType t :
        client.resources(io.ssp.api.v1alpha1.ClusterEndpointType.class).list().getItems()) {
      endpointTypes.put(t.getMetadata().getName(), t);
    }
    ComponentRelease release = Releases.build(component, workload, type, traits, endpointTypes);
    if (release.getSpec().build != null && release.getSpec().build.repository == null) {
      // The release records where its source is (production rebuilds from it, plan week 12).
      io.ssp.api.v1alpha1.Application app =
          client
              .resources(io.ssp.api.v1alpha1.Application.class)
              .withName(ns.substring(Constants.APPLICATION_NAMESPACE_PREFIX.length()))
              .get();
      if (app != null && app.getSpec().repository != null) {
        release.getSpec().build =
            io.fabric8.kubernetes.client.utils.Serialization.clone(release.getSpec().build);
        release.getSpec().build.repository = app.getSpec().repository.url;
      }
    }
    String application =
        ns.startsWith(Constants.APPLICATION_NAMESPACE_PREFIX)
            ? ns.substring(Constants.APPLICATION_NAMESPACE_PREFIX.length())
            : ns;
    try {
      // Only releases that render become releases.
      // Placeholder gateways: environments fill in their own when a binding renders.
      io.ssp.api.v1alpha1.EnvironmentSpec.Gateway placeholder =
          new io.ssp.api.v1alpha1.EnvironmentSpec.Gateway();
      placeholder.name = "gateway";
      placeholder.namespace = "gateway";
      placeholder.host = "example.invalid";
      renderer.render(
          Releases.renderInput(release, application, "", placeholder, null, placeholder),
          Budget.defaults());
    } catch (TemplateException e) {
      return waiting(component, "Invalid", e.getMessage());
    }
    String releaseName = release.getMetadata().getName();
    if (client.resources(ComponentRelease.class).inNamespace(ns).withName(releaseName).get()
        == null) {
      LOG.infof("component %s/%s: new release %s", ns, name, releaseName);
      client.resources(ComponentRelease.class).inNamespace(ns).resource(release).create();
    }
    status.latestRelease = releaseName;
    set(component, Conditions.RELEASED, Conditions.TRUE, "Released", releaseName);
    set(component, Conditions.READY, Conditions.TRUE, "Released", "latest release " + releaseName);
    return UpdateControl.patchStatus(component);
  }

  /**
   * Builds the component at the commit Flux has fetched for the application, once per commit (plan
   * week 10): a push becomes a BuildRun {@code <component>-<commit>}.
   */
  @SuppressWarnings("unchecked")
  private void autoBuild(Component component) {
    if (component.getSpec().build == null) {
      return;
    }
    String ns = component.getMetadata().getNamespace();
    var source =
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
    if (!sha.matches("[0-9a-f]{7,40}") || sha.equals(component.getStatus().lastBuiltRevision)) {
      return;
    }
    String name = component.getMetadata().getName() + "-" + sha.substring(0, 7);
    if (client.resources(BuildRun.class).inNamespace(ns).withName(name).get() == null) {
      BuildRun run = new BuildRun();
      run.setMetadata(
          new io.fabric8.kubernetes.api.model.ObjectMetaBuilder()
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
    component.getStatus().lastBuiltRevision = sha;
  }

  private UpdateControl<Component> waiting(Component c, String reason, String message) {
    set(c, Conditions.RELEASED, Conditions.FALSE, reason, message);
    set(c, Conditions.READY, Conditions.FALSE, reason, message);
    return UpdateControl.patchStatus(c).rescheduleAfter(Duration.ofSeconds(30));
  }

  private static void set(Component c, String type, String status, String reason, String message) {
    Conditions.set(
        c.getStatus().conditions, type, status, reason, message, c.getMetadata().getGeneration());
  }
}
