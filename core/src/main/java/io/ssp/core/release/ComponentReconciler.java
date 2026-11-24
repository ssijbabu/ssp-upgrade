package io.ssp.core.release;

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
@ControllerConfiguration(name = "component")
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = {"workloads", "clustercomponenttypes", "clustertraits"},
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
  private final io.ssp.core.hooks.Pipeline pipeline;
  private final ComponentRenderer renderer = new ComponentRenderer();

  public ComponentReconciler(KubernetesClient client, io.ssp.core.hooks.Pipeline pipeline) {
    this.client = client;
    this.pipeline = pipeline;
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
    return List.of(new InformerEventSource<>(workloads, context));
  }

  @Override
  public UpdateControl<Component> reconcile(Component component, Context<Component> context) {
    ComponentStatus status =
        component.getStatus() == null ? new ComponentStatus() : component.getStatus();
    component.setStatus(status);
    status.observedGeneration = component.getMetadata().getGeneration();
    // Modules report on the component under their own field manager (ADR-013); core never writes
    // their sections back.
    status.extensions = new LinkedHashMap<>();
    String ns = component.getMetadata().getNamespace();
    String name = component.getMetadata().getName();

    if (Boolean.FALSE.equals(component.getSpec().autoRelease)) {
      set(component, Conditions.RELEASED, Conditions.TRUE, "Manual", "autoRelease is off");
      return UpdateControl.patchStatus(component);
    }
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
          "the Workload has no image yet (set one, or let a build module set it)");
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
    String application =
        ns.startsWith(Constants.APPLICATION_NAMESPACE_PREFIX)
            ? ns.substring(Constants.APPLICATION_NAMESPACE_PREFIX.length())
            : ns;
    // Modules freeze what they need into the release (ADR-013 contract 6, phase Freeze).
    io.ssp.api.modules.Hooks.Request request = new io.ssp.api.modules.Hooks.Request();
    request.application = application;
    request.component =
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().valueToTree(component);
    request.workload =
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().valueToTree(workload);
    io.ssp.core.hooks.Pipeline.Result frozen =
        pipeline.run(io.ssp.api.modules.RenderHookSpec.FREEZE, request);
    if (frozen.fail != null) {
      return waiting(component, frozen.fail.reason, frozen.fail.message);
    }
    if (frozen.wait != null) {
      return waiting(component, frozen.wait.reason, frozen.wait.message);
    }
    ComponentRelease release =
        Releases.build(component, workload, type, traits, frozen.sections);
    try {
      // Only releases that render become releases.
      renderer.render(Releases.renderInput(release, application, "", null), Budget.defaults());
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
