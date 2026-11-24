package io.ssp.modules.build;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.javaoperatorsdk.operator.api.config.informer.InformerEventSourceConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Cleaner;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.DeleteControl;
import io.javaoperatorsdk.operator.api.reconciler.EventSourceContext;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.processing.GroupVersionKind;
import io.javaoperatorsdk.operator.processing.event.ResourceID;
import io.javaoperatorsdk.operator.processing.event.source.EventSource;
import io.javaoperatorsdk.operator.processing.event.source.informer.InformerEventSource;
import io.quarkiverse.operatorsdk.annotations.RBACRule;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.Workload;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildRunStatus;
import io.ssp.modules.build.api.BuildSpec;
import io.ssp.modules.build.api.BuildTemplate;
import io.ssp.sdk.Apply;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.OcmObjects;
import io.ssp.template.TemplateException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jboss.logging.Logger;

/**
 * Runs a {@link BuildRun} (plan week 10): renders the component's {@link BuildTemplate} into an
 * Argo Workflow, delivers it to a build cluster ({@code ssp.io/plane=build}) as a ManifestWork that
 * runs as {@code ssp-builds/ssp-builder}, follows the workflow through status feedback, and writes
 * the pushed image's digest to the component's Workload, which makes a new release.
 */
@ControllerConfiguration(name = "buildrun")
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = {"workloads", "components", "applications"},
    verbs = {"get", "list", "watch"})
@RBACRule(
    apiGroups = "build.ssp.io",
    resources = {"buildtemplates", "buildruns", "buildruns/status"},
    verbs = {"get", "list", "watch", "create", "patch", "update"})
@RBACRule(
    apiGroups = "source.toolkit.fluxcd.io",
    resources = "gitrepositories",
    verbs = {"get", "list", "watch"})
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = "workloads",
    verbs = {"patch", "update"})
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = "components/status",
    verbs = {"get", "patch", "update"})
// Builds run as the build cluster's ssp-builder: SSP must be allowed to use that executor.
@RBACRule(
    apiGroups = "work.open-cluster-management.io",
    resources = "manifestworks",
    resourceNames = "system:serviceaccount:ssp-builds:ssp-builder",
    verbs = "execute-as")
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
public class BuildRunReconciler implements Reconciler<BuildRun>, Cleaner<BuildRun> {

  static final String FIELD_MANAGER = "ssp-build";
  static final GroupVersionKind MANIFEST_WORK =
      new GroupVersionKind("work.open-cluster-management.io", "v1", "ManifestWork");
  private static final Logger LOG = Logger.getLogger(BuildRunReconciler.class);

  private final KubernetesClient client;
  private final Apply apply;
  private final BuildSettings settings;

  @jakarta.inject.Inject
  public BuildRunReconciler(KubernetesClient client, BuildSettings settings) {
    this(client, Apply.serverSide(FIELD_MANAGER), settings);
  }

  BuildRunReconciler(KubernetesClient client, Apply apply, BuildSettings settings) {
    this.client = client;
    this.apply = apply;
    this.settings = settings;
  }

  /** The build's work reports progress. */
  @Override
  public List<EventSource<?, BuildRun>> prepareEventSources(EventSourceContext<BuildRun> context) {
    var works =
        InformerEventSourceConfiguration.from(MANIFEST_WORK, BuildRun.class)
            .withName("build-works")
            .withLabelSelector(Builds.LABEL_BUILD_RUN)
            .withSecondaryToPrimaryMapper((GenericKubernetesResource w) ->
                Set.of(
                    new ResourceID(
                        w.getMetadata().getLabels().get(Builds.LABEL_BUILD_RUN),
                        Constants.APPLICATION_NAMESPACE_PREFIX
                            + w.getMetadata().getLabels().get(Constants.LABEL_APPLICATION))))
            .build();
    return List.of(new InformerEventSource<>(works, context));
  }

  @Override
  public UpdateControl<BuildRun> reconcile(BuildRun run, Context<BuildRun> context) {
    BuildRunStatus status = run.getStatus() == null ? new BuildRunStatus() : run.getStatus();
    run.setStatus(status);
    status.observedGeneration = run.getMetadata().getGeneration();
    String ns = run.getMetadata().getNamespace();
    String application = ns.substring(Constants.APPLICATION_NAMESPACE_PREFIX.length());
    if ("Succeeded".equals(status.phase) || "Failed".equals(status.phase)) {
      releaseWork(application, run);
      return UpdateControl.noUpdate();
    }
    if (run.getSpec().template != null) {
      return standalone(run, application);
    }
    Component component =
        client.resources(Component.class).inNamespace(ns).withName(run.getSpec().component).get();
    // A rebuild of an exported release carries its build; there is no Component in this stack.
    BuildSpec build =
        run.getSpec().build != null
            ? run.getSpec().build
            : component == null
                ? null
                : Extensions.get(
                    component.getSpec().extensions, BuildSpec.SECTION, BuildSpec.class);
    if (build == null) {
      return failed(run, "component " + run.getSpec().component + " has no spec.extensions.build");
    }
    BuildTemplate template = client.resources(BuildTemplate.class).withName(build.template).get();
    if (template == null) {
      return failed(run, "BuildTemplate " + build.template + " not found");
    }
    String url = build.repository;
    if (url == null) {
      Application app = client.resources(Application.class).withName(application).get();
      url = app == null || app.getSpec().repository == null ? null : app.getSpec().repository.url;
    }
    if (url == null) {
      return failed(
          run,
          "no repository: set the component's spec.build.repository or the application's spec.repository");
    }

    // The work on the build cluster: created once, then only read.
    String name = Builds.name(application, run);
    GenericKubernetesResource work =
        status.cluster == null
            ? null
            : client
                .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
                .inNamespace(status.cluster)
                .withName(name)
                .get();
    if (work == null) {
      String cluster = buildCluster();
      if (cluster == null) {
        status.phase = "Pending";
        status.message =
            "no build cluster available (a ManagedCluster labelled ssp.io/plane=build)";
        set(run, Conditions.READY, Conditions.FALSE, "NoBuildCluster", status.message);
        return UpdateControl.patchStatus(run).rescheduleAfter(Duration.ofSeconds(30));
      }
      JsonNode workflow;
      try {
        workflow =
            Builds.workflow(
                new Builds.Input(application, run, build, url, template.getSpec(), settings));
      } catch (TemplateException e) {
        return failed(run, e.getMessage());
      }
      apply.apply(client, Builds.work(application, run, cluster, workflow));
      LOG.infof("build %s/%s: workflow %s on %s", ns, run.getMetadata().getName(), name, cluster);
      status.cluster = cluster;
      status.workflow = name;
      status.phase = "Pending";
      if (component != null && run.getSpec().release == null) {
        setLatest(component, run);
      }
      set(
          run,
          Conditions.READY,
          Conditions.FALSE,
          "Pending",
          "workflow " + name + " sent to " + cluster);
      return UpdateControl.patchStatus(run).rescheduleAfter(Duration.ofSeconds(10));
    }

    Map<String, String> fb = Builds.feedback(work);
    status.startedAt = fb.getOrDefault("startedAt", status.startedAt);
    String phase = fb.getOrDefault("phase", "Pending");
    status.phase =
        switch (phase) {
          case "Succeeded" -> "Succeeded";
          case "Failed", "Error" -> "Failed";
          case "Running" -> "Running";
          default -> "Pending";
        };
    status.message = fb.get("message");
    if ("Failed".equals(status.phase)) {
      status.finishedAt = fb.get("finishedAt");
      set(
          run,
          Conditions.READY,
          Conditions.FALSE,
          "Failed",
          status.message == null ? "the workflow failed" : status.message);
      releaseWork(application, run);
      io.ssp.sdk.Events.warning(
          client,
          run,
          "BuildFailed",
          status.message == null ? "the workflow failed" : status.message);
      return UpdateControl.patchStatus(run);
    }
    if ("Succeeded".equals(status.phase)) {
      String digest = fb.get("digest");
      if (digest == null || !digest.startsWith("sha256:")) {
        status.phase = "Running";
        set(
            run,
            Conditions.READY,
            Conditions.FALSE,
            "WaitingForDigest",
            "the workflow succeeded; waiting for its digest output");
        return UpdateControl.patchStatus(run).rescheduleAfter(Duration.ofSeconds(10));
      }
      status.finishedAt = fb.get("finishedAt");
      status.image =
          settings.pullRegistry()
              + "/"
              + Builds.repositoryPath(application, run.getSpec().component)
              + "@"
              + digest.trim();
      // A rebuild's image is used by the binding that asked for it, not written to a Workload.
      String changed = run.getSpec().release == null ? updateWorkload(ns, run, status.image) : "";
      set(run, Conditions.READY, Conditions.TRUE, "Succeeded", status.image + changed);
      releaseWork(application, run);
      io.ssp.sdk.Events.normal(client, run, "BuildSucceeded", status.image);
      return UpdateControl.patchStatus(run);
    }
    set(
        run,
        Conditions.READY,
        Conditions.FALSE,
        status.phase,
        "workflow " + name + " on " + status.cluster + " is " + phase);
    return UpdateControl.patchStatus(run).rescheduleAfter(Duration.ofSeconds(15));
  }

  /**
   * Writes the image (and the commit) to the component's Workload, as its own field manager, so
   * Flux, which applies the rest of the Workload from Git, keeps its fields. An unchanged digest
   * changes nothing (no new release).
   */
  private String updateWorkload(String ns, BuildRun run, String image) {
    Workload w =
        client.resources(Workload.class).inNamespace(ns).list().getItems().stream()
            .filter(x -> run.getSpec().component.equals(x.getSpec().component))
            .findFirst()
            .orElse(null);
    if (w == null) {
      return "; no Workload for the component yet";
    }
    if (w.getSpec().container != null && image.equals(w.getSpec().container.image)) {
      return "; same image as running, nothing to release";
    }
    GenericKubernetesResource patch = new GenericKubernetesResource();
    patch.setApiVersion("ssp.io/v1alpha1");
    patch.setKind("Workload");
    patch.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder()
            .withName(w.getMetadata().getName())
            .withNamespace(ns)
            .withAnnotations(
                Map.of(
                    "ssp.io/source-commit",
                    run.getSpec().revision,
                    Builds.LABEL_BUILD_RUN,
                    run.getMetadata().getName()))
            .build());
    patch.setAdditionalProperty(
        "spec", Map.of("component", run.getSpec().component, "container", Map.of("image", image)));
    client
        .genericKubernetesResources("ssp.io/v1beta2", "Workload")
        .inNamespace(ns)
        .resource(patch)
        .fieldManager(FIELD_MANAGER)
        .forceConflicts()
        .serverSideApply();
    LOG.infof(
        "build %s/%s: Workload %s now runs %s",
        ns, run.getMetadata().getName(), w.getMetadata().getName(), image);
    return "; written to Workload " + w.getMetadata().getName();
  }

  private void setLatest(Component component, BuildRun run) {
    try {
      BuildStatus.update(client, component, s -> s.latestBuild = run.getMetadata().getName());
    } catch (RuntimeException e) {
      LOG.debugf(
          "could not record the latest build of %s: %s",
          component.getMetadata().getName(), e.getMessage());
    }
  }

  /** An available build cluster, by name. */
  @SuppressWarnings("unchecked")
  private String buildCluster() {
    return client
        .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT)
        .withLabel("ssp.io/plane", "build")
        .list()
        .getItems()
        .stream()
        .filter(mc ->
            mc.getAdditionalProperties().get("status") instanceof Map<?, ?> st
                && ((List<Map<String, Object>>)
                        ((Map<String, Object>) st).getOrDefault("conditions", List.of()))
                    .stream()
                        .anyMatch(c ->
                            "ManagedClusterConditionAvailable".equals(c.get("type"))
                                && "True".equals(c.get("status"))))
        .map(mc -> mc.getMetadata().getName())
        .sorted()
        .findFirst()
        .orElse(null);
  }

  /** A standalone workflow (plan week 21): run the template, report its phase, no image. */
  private UpdateControl<BuildRun> standalone(BuildRun run, String application) {
    BuildRunStatus status = run.getStatus();
    BuildTemplate template =
        client.resources(BuildTemplate.class).withName(run.getSpec().template).get();
    if (template == null) {
      return failed(run, "BuildTemplate " + run.getSpec().template + " not found");
    }
    String name = Builds.name(application, run);
    GenericKubernetesResource work =
        status.cluster == null
            ? null
            : client
                .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
                .inNamespace(status.cluster)
                .withName(name)
                .get();
    if (work == null) {
      String cluster = buildCluster();
      if (cluster == null) {
        status.phase = "Pending";
        set(
            run,
            Conditions.READY,
            Conditions.FALSE,
            "NoBuildCluster",
            "no build cluster available");
        return UpdateControl.patchStatus(run).rescheduleAfter(Duration.ofSeconds(30));
      }
      try {
        apply.apply(
            client,
            Builds.work(
                application,
                run,
                cluster,
                Builds.standaloneWorkflow(application, run, template.getSpec())));
      } catch (TemplateException e) {
        return failed(run, e.getMessage());
      }
      status.cluster = cluster;
      status.workflow = name;
      status.phase = "Pending";
      set(
          run,
          Conditions.READY,
          Conditions.FALSE,
          "Pending",
          "workflow " + name + " sent to " + cluster);
      return UpdateControl.patchStatus(run).rescheduleAfter(Duration.ofSeconds(10));
    }
    Map<String, String> fb = Builds.feedback(work);
    status.startedAt = fb.getOrDefault("startedAt", status.startedAt);
    String phase = fb.getOrDefault("phase", "Pending");
    status.message = fb.get("message");
    if ("Succeeded".equals(phase) || "Failed".equals(phase) || "Error".equals(phase)) {
      status.phase = "Succeeded".equals(phase) ? "Succeeded" : "Failed";
      status.finishedAt = fb.get("finishedAt");
      set(
          run,
          Conditions.READY,
          "Succeeded".equals(phase) ? Conditions.TRUE : Conditions.FALSE,
          status.phase,
          status.message == null ? "workflow " + phase : status.message);
      releaseWork(application, run);
      return UpdateControl.patchStatus(run);
    }
    status.phase = "Running".equals(phase) ? "Running" : "Pending";
    set(run, Conditions.READY, Conditions.FALSE, status.phase, "workflow " + name + " is " + phase);
    return UpdateControl.patchStatus(run).rescheduleAfter(Duration.ofSeconds(15));
  }

  /**
   * Deleting a BuildRun removes its work. A build still running is stopped: its work is switched to
   * foreground deletion first, so the workflow goes with it.
   */
  @Override
  public DeleteControl cleanup(BuildRun run, Context<BuildRun> context) {
    if (run.getStatus() != null && run.getStatus().cluster != null) {
      String application =
          run.getMetadata()
              .getNamespace()
              .substring(Constants.APPLICATION_NAMESPACE_PREFIX.length());
      var work =
          client
              .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
              .inNamespace(run.getStatus().cluster)
              .withName(Builds.name(application, run));
      if (work.get() != null) {
        if (!"Succeeded".equals(run.getStatus().phase) && !"Failed".equals(run.getStatus().phase)) {
          work.edit(w -> {
            @SuppressWarnings("unchecked")
            var spec = (Map<String, Object>) w.getAdditionalProperties().get("spec");
            spec.put("deleteOption", Map.of("propagationPolicy", "Foreground"));
            return w;
          });
        }
        work.delete();
      }
    }
    return DeleteControl.defaultDelete();
  }

  /** A finished build's work is deleted; the workflow stays until Argo's TTL (orphaned). */
  private void releaseWork(String application, BuildRun run) {
    if (run.getStatus().cluster == null) {
      return;
    }
    client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
        .inNamespace(run.getStatus().cluster)
        .withName(Builds.name(application, run))
        .delete();
  }

  private UpdateControl<BuildRun> failed(BuildRun run, String message) {
    run.getStatus().phase = "Failed";
    run.getStatus().message = message;
    set(run, Conditions.READY, Conditions.FALSE, "Failed", message);
    return UpdateControl.patchStatus(run);
  }

  private static void set(BuildRun run, String type, String status, String reason, String message) {
    Conditions.set(
        run.getStatus().conditions,
        type,
        status,
        reason,
        message == null ? "" : message,
        run.getMetadata().getGeneration());
  }
}
