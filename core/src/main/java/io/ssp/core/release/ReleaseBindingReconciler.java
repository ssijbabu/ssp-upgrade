package io.ssp.core.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.javaoperatorsdk.operator.api.config.informer.InformerEventSourceConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.EventSourceContext;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.processing.GroupVersionKind;
import io.javaoperatorsdk.operator.processing.event.ResourceID;
import io.javaoperatorsdk.operator.processing.event.source.EventSource;
import io.javaoperatorsdk.operator.processing.event.source.informer.InformerEventSource;
import io.quarkiverse.operatorsdk.annotations.RBACRule;
import io.ssp.api.modules.Hooks;
import io.ssp.api.modules.RenderHookSpec;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import io.ssp.core.hooks.Gates;
import io.ssp.core.hooks.Pipeline;
import io.ssp.sdk.Apply;
import io.ssp.sdk.Events;
import io.ssp.sdk.OcmObjects;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import io.ssp.template.TemplateException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jboss.logging.Logger;

/**
 * Delivers a {@link ReleaseBinding} (plan week 7): resolves the release (pinned, or the component's
 * latest) and the environment, renders the release's frozen type and traits with the binding's
 * overrides, and writes a {@code Placement} and a {@code ManifestWorkReplicaSet} running as {@code
 * ssp-app-<application>}. The replica set is only updated when the render changes. {@code state:
 * Undeploy} removes both. Status comes from the replica set's summary and each cluster's work.
 */
@RBACRule(
    apiGroups = "",
    resources = "events",
    verbs = {"create", "patch"})
@ControllerConfiguration(name = "releasebinding")
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = {
      "componentreleases",
      "components",
      "environments",
      "applications",
      "promotionpaths"
    },
    verbs = {"get", "list", "watch"})
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = "placements",
    verbs = {"get", "list", "watch", "create", "update", "patch", "delete"})
@RBACRule(
    apiGroups = "work.open-cluster-management.io",
    resources = "manifestworkreplicasets",
    verbs = {"get", "list", "watch", "create", "update", "patch", "delete"})
@RBACRule(
    apiGroups = "work.open-cluster-management.io",
    resources = "manifestworks",
    verbs = {"get", "list", "watch"})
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
public class ReleaseBindingReconciler implements Reconciler<ReleaseBinding> {

  static final String FIELD_MANAGER = "ssp-release-controller";
  static final Duration RECHECK_WHILE_CHANGING = Duration.ofSeconds(20);
  static final Duration RECHECK_WHEN_STABLE = Duration.ofMinutes(10);
  static final GroupVersionKind MWRS =
      new GroupVersionKind("work.open-cluster-management.io", "v1alpha1", "ManifestWorkReplicaSet");

  private static final Logger LOG = Logger.getLogger(ReleaseBindingReconciler.class);

  private final KubernetesClient client;
  private final Apply apply;
  private final Pipeline pipeline;
  private final Gates gates;
  private final ComponentRenderer renderer = new ComponentRenderer();

  @jakarta.inject.Inject
  public ReleaseBindingReconciler(KubernetesClient client, Pipeline pipeline, Gates gates) {
    this(client, Apply.serverSide(FIELD_MANAGER), pipeline, gates);
  }

  ReleaseBindingReconciler(KubernetesClient client, Apply apply, Pipeline pipeline, Gates gates) {
    this.client = client;
    this.apply = apply;
    this.pipeline = pipeline;
    this.gates = gates;
  }

  /** Replica set status changes and new component releases reconcile the binding. */
  @Override
  public List<EventSource<?, ReleaseBinding>> prepareEventSources(
      EventSourceContext<ReleaseBinding> context) {
    var replicaSets =
        InformerEventSourceConfiguration.from(MWRS, ReleaseBinding.class)
            .withName("replica-sets")
            .withLabelSelector(Constants.LABEL_RELEASE_BINDING)
            .withSecondaryToPrimaryMapper((GenericKubernetesResource r) ->
                Set.of(
                    new ResourceID(
                        r.getMetadata().getLabels().get(Constants.LABEL_RELEASE_BINDING),
                        r.getMetadata().getNamespace())))
            .build();
    var components =
        InformerEventSourceConfiguration.from(Component.class, ReleaseBinding.class)
            .withName("components")
            .withSecondaryToPrimaryMapper((Component c) ->
                Set.copyOf(
                    context
                        .getPrimaryCache()
                        .list(
                            c.getMetadata().getNamespace(),
                            b -> c.getMetadata().getName().equals(b.getSpec().component))
                        .map(ResourceID::fromResource)
                        .toList()))
            .build();
    // The application's bound sets and the environment decide the Placement.
    var applications =
        InformerEventSourceConfiguration.from(Application.class, ReleaseBinding.class)
            .withName("applications")
            .withSecondaryToPrimaryMapper((Application app) ->
                Set.copyOf(
                    context
                        .getPrimaryCache()
                        .list(Constants.APPLICATION_NAMESPACE_PREFIX + app.getMetadata().getName())
                        .map(ResourceID::fromResource)
                        .toList()))
            .build();
    var environments =
        InformerEventSourceConfiguration.from(Environment.class, ReleaseBinding.class)
            .withName("environments")
            .withSecondaryToPrimaryMapper((Environment env) ->
                Set.copyOf(
                    context
                        .getPrimaryCache()
                        .list(b -> env.getMetadata().getName().equals(b.getSpec().environment))
                        .map(ResourceID::fromResource)
                        .toList()))
            .build();
    return List.of(
        new InformerEventSource<>(replicaSets, context),
        new InformerEventSource<>(components, context),
        new InformerEventSource<>(applications, context),
        new InformerEventSource<>(environments, context));
  }

  @Override
  public UpdateControl<ReleaseBinding> reconcile(
      ReleaseBinding b, Context<ReleaseBinding> context) {
    ReleaseBindingStatus status =
        b.getStatus() == null ? new ReleaseBindingStatus() : b.getStatus();
    b.setStatus(status);
    status.observedGeneration = b.getMetadata().getGeneration();
    String ns = b.getMetadata().getNamespace();
    if (!ns.startsWith(Constants.APPLICATION_NAMESPACE_PREFIX)) {
      return failed(
          b,
          Conditions.RENDERED,
          "NotInApplicationNamespace",
          "release bindings live in app-<application> namespaces");
    }
    String application = ns.substring(Constants.APPLICATION_NAMESPACE_PREFIX.length());

    // 1. The release.
    String releaseName = b.getSpec().release;
    if (releaseName == null) {
      Component c =
          client.resources(Component.class).inNamespace(ns).withName(b.getSpec().component).get();
      if (c == null || c.getStatus() == null || c.getStatus().latestRelease == null) {
        return failed(
            b,
            Conditions.RENDERED,
            "NoRelease",
            "component " + b.getSpec().component + " has no release yet");
      }
      releaseName = c.getStatus().latestRelease;
    }
    ComponentRelease release =
        client.resources(ComponentRelease.class).inNamespace(ns).withName(releaseName).get();
    if (release == null) {
      return failed(
          b,
          Conditions.RENDERED,
          "ReleaseNotFound",
          "ComponentRelease " + releaseName + " not found");
    }
    String component = release.getSpec().component;
    if (b.getSpec().component != null && !b.getSpec().component.equals(component)) {
      return failed(
          b,
          Conditions.RENDERED,
          "WrongComponent",
          "release "
              + releaseName
              + " is of component "
              + component
              + ", not "
              + b.getSpec().component);
    }
    String name =
        status.placement != null
            ? status.placement
            : Delivery.name(component, b.getSpec().environment);

    // 2. Undeploy.
    if ("Undeploy".equals(b.getSpec().state)) {
      status.release = releaseName;
      status.pendingRelease = null;
      deleteDelivery(ns, name);
      status.clusters = new ArrayList<>();
      status.placement = null;
      status.manifestWorkReplicaSet = null;
      status.extensions = new java.util.LinkedHashMap<>();
      set(b, Conditions.RENDERED, Conditions.TRUE, "Undeployed", "state is Undeploy");
      set(b, Conditions.DELIVERED, Conditions.FALSE, "Undeployed", "removed from the clusters");
      set(b, Conditions.READY, Conditions.TRUE, "Undeployed", "removed from the clusters");
      return UpdateControl.patchStatus(b).rescheduleAfter(RECHECK_WHEN_STABLE);
    }

    // 3. Environment and the application's cluster sets.
    Environment env = client.resources(Environment.class).withName(b.getSpec().environment).get();
    if (env == null) {
      return failed(
          b,
          Conditions.RENDERED,
          "EnvironmentNotFound",
          "Environment " + b.getSpec().environment + " not found");
    }
    Application app = client.resources(Application.class).withName(application).get();
    List<String> sets =
        app == null || app.getStatus() == null ? List.of() : app.getStatus().boundClusterSets;
    if (sets.isEmpty()) {
      return failed(
          b,
          Conditions.RENDERED,
          "NoClusterSets",
          "application " + application + " has no bound cluster sets");
    }

    // 3a. A new release rolls out only in a change window.
    String delivered = deliveredRelease(ns, name);
    if (!releaseName.equals(delivered)
        && !ChangeWindows.open(env.getSpec().changeWindows, java.time.Instant.now())) {
      if (!releaseName.equals(status.pendingRelease)) {
        Events.normal(
            client, b, "OutsideChangeWindow", releaseName + " waits for the next change window");
      }
      status.pendingRelease = releaseName;
      status.release = delivered;
      String when =
          ChangeWindows.nextOpening(env.getSpec().changeWindows, java.time.Instant.now())
              .map(t -> "; the next window opens at " + t)
              .orElse("");
      set(
          b,
          Conditions.READY,
          Conditions.FALSE,
          "OutsideChangeWindow",
          releaseName
              + " waits for a change window ("
              + ChangeWindows.describe(env.getSpec().changeWindows)
              + ")"
              + when
              + (delivered == null ? "" : "; " + delivered + " keeps running"));
      return UpdateControl.patchStatus(b)
          .rescheduleAfter(
              ChangeWindows.recheck(env.getSpec().changeWindows, java.time.Instant.now()));
    }

    // 3b. Modules before the render (ADR-013): resources ready, rebuilt image, dependencies,
    // release lines. Any of them may hold the binding or refuse it.
    Hooks.Request request = new Hooks.Request();
    request.application = application;
    request.environment = b.getSpec().environment;
    request.binding = io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().valueToTree(b);
    request.release =
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().valueToTree(release);
    request.environmentObject =
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().valueToTree(env);
    Pipeline.Result pre = pipeline.run(RenderHookSpec.PRE_RENDER, request);
    java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> reports =
        new java.util.LinkedHashMap<>(pre.status);
    List<Hooks.Condition> moduleConditions = new ArrayList<>(pre.conditions);
    if (pre.fail != null) {
      status.extensions = reports;
      setModuleConditions(b, moduleConditions);
      return failed(b, Conditions.RENDERED, pre.fail.reason, pre.fail.message);
    }
    if (pre.wait != null) {
      status.pendingRelease = pre.pendingRelease != null ? pre.pendingRelease : releaseName;
      status.release = delivered;
      status.extensions = reports;
      setModuleConditions(b, moduleConditions);
      set(b, Conditions.READY, Conditions.FALSE, pre.wait.reason, pre.wait.message);
      return UpdateControl.patchStatus(b)
          .rescheduleAfter(
              pre.wait.recheckSeconds == null
                  ? RECHECK_WHILE_CHANGING
                  : Duration.ofSeconds(pre.wait.recheckSeconds));
    }
    ComponentRelease toRender = release;
    if (pre.image != null) {
      toRender = withImage(toRender, pre.image);
    }
    toRender = withEnv(toRender, pre.env);
    String deployed = pre.rename != null ? pre.rename : component;
    name = Delivery.name(deployed, b.getSpec().environment);
    // PostRender hooks render under the same name (release lines).
    pre.inputs.put(
        "core",
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper()
            .createObjectNode()
            .put("deployedAs", deployed)
            .put("component", component));

    status.release = releaseName;
    status.pendingRelease = null;
    recordHistory(status, releaseName, java.time.Instant.now());

    // 4. Render the frozen release with the binding's overrides.
    List<ObjectNode> manifests;
    try {
      ComponentRenderer.Input input =
          Releases.renderInput(
              toRender, application, b.getSpec().environment, b.getSpec().overrides);
      if (!deployed.equals(component)) {
        input = ComponentRenderer.renamed(input, deployed);
      }
      manifests = renderer.render(input, Budget.defaults());
    } catch (TemplateException e) {
      return failed(b, Conditions.RENDERED, "RenderFailed", e.getMessage());
    }

    // 4b. Modules after the render: endpoints and gateway routes, canaries, alert rules, adoption.
    request.release =
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().valueToTree(toRender);
    request.manifests = manifests;
    request.inputs = pre.inputs;
    Pipeline.Result post = pipeline.run(RenderHookSpec.POST_RENDER, request);
    reports.putAll(post.status);
    moduleConditions.addAll(post.conditions);
    status.extensions = reports;
    setModuleConditions(b, moduleConditions);
    if (post.fail != null) {
      return failed(b, Conditions.RENDERED, post.fail.reason, post.fail.message);
    }
    if (post.wait != null) {
      set(b, Conditions.READY, Conditions.FALSE, post.wait.reason, post.wait.message);
      return UpdateControl.patchStatus(b).rescheduleAfter(RECHECK_WHILE_CHANGING);
    }
    manifests = post.manifests;
    set(
        b,
        Conditions.RENDERED,
        Conditions.TRUE,
        "Rendered",
        manifests.size()
            + " objects from "
            + releaseName
            + (post.called.isEmpty() && pre.called.isEmpty()
                ? ""
                : " (modules: "
                    + String.join(
                        ", ",
                        new java.util.TreeSet<>(
                            java.util.stream.Stream.concat(
                                    pre.called.stream(), post.called.stream())
                                .toList()))
                    + ")"));

    // 5. Placement and replica set; the replica set only when its render changed.
    apply.apply(client, Delivery.placement(b, deployed, sets, env.getSpec()));
    GenericKubernetesResource desired = Delivery.replicaSet(b, deployed, application, manifests);
    if (post.readOnly) {
      Delivery.readOnly(desired);
    }
    Map<String, String> annotations =
        new java.util.LinkedHashMap<>(desired.getMetadata().getAnnotations());
    annotations.put(Constants.LABEL_RELEASE, releaseName);
    desired.getMetadata().setAnnotations(annotations);
    var ref =
        client
            .genericKubernetesResources(OcmObjects.MANIFEST_WORK_REPLICA_SET_CONTEXT)
            .inNamespace(ns)
            .withName(name);
    GenericKubernetesResource current = ref.get();
    String hash = desired.getMetadata().getAnnotations().get(Delivery.ANNOTATION_RENDER_HASH);
    if (current == null || !hash.equals(annotation(current, Delivery.ANNOTATION_RENDER_HASH))) {
      LOG.infof(
          "binding %s/%s: delivering %s (%s)", ns, b.getMetadata().getName(), releaseName, hash);
      current = apply.apply(client, desired);
      Events.normal(
          client, b, "Delivering", "delivering " + releaseName + " to " + b.getSpec().environment);
    }
    status.placement = name;
    status.manifestWorkReplicaSet = name;

    // 6. Status.
    status.clusters = clusterStates(ns, name);
    Map<?, ?> summary = summary(current);
    long total = number(summary, "total");
    long available = number(summary, "available");
    long degraded = number(summary, "degraded");
    long applied = number(summary, "applied");
    String counts =
        applied
            + "/"
            + total
            + " applied, "
            + available
            + "/"
            + total
            + " available"
            + (degraded > 0 ? ", " + degraded + " degraded" : "");
    set(
        b,
        Conditions.DELIVERED,
        total > 0 ? Conditions.TRUE : Conditions.FALSE,
        total > 0 ? "Delivered" : "NoClusters",
        total > 0
            ? counts
            : "no cluster of "
                + String.join(", ", sets)
                + " is in environment "
                + b.getSpec().environment);
    // OCM's "available" means the objects exist; every cluster must also be fully rolled out.
    boolean allAvailable =
        status.clusters.size() == total
            && status.clusters.stream().allMatch(c -> ClusterHealth.AVAILABLE.equals(c.state));
    boolean ready = total > 0 && allAvailable;
    if (total > 0 && !ready) {
      counts = byState(status.clusters);
    }
    set(
        b,
        Conditions.AVAILABLE,
        ready ? Conditions.TRUE : Conditions.FALSE,
        ready ? "Available" : "NotAvailable",
        counts);

    // 7. Readiness gates (ADR-013 contract 3): every gate's condition must be True.
    GateCheck gate = checkGates(b, null, request);
    if (ready && !gate.open) {
      set(b, Conditions.READY, Conditions.FALSE, gate.reason, gate.message);
      return UpdateControl.patchStatus(b).rescheduleAfter(RECHECK_WHILE_CHANGING);
    }
    set(
        b,
        Conditions.READY,
        ready ? Conditions.TRUE : Conditions.FALSE,
        ready ? "Available" : "Delivering",
        ready ? releaseName + " runs on " + total + " cluster(s)" : counts);
    return UpdateControl.patchStatus(b)
        .rescheduleAfter(ready ? RECHECK_WHEN_STABLE : RECHECK_WHILE_CHANGING);
  }

  /** Whether the binding's gates are open, and if not, why. */
  record GateCheck(boolean open, String reason, String message) {}

  static final String GATES_READY = "GatesReady";

  private GateCheck checkGates(ReleaseBinding b, Pipeline unused, Hooks.Request request) {
    var g = gates.of(b, Pipeline.vars(request));
    List<String> waiting = new ArrayList<>();
    List<String> timedOut = new ArrayList<>();
    java.time.Instant since =
        Conditions.find(b.getStatus().conditions, GATES_READY)
            .filter(c -> Conditions.FALSE.equals(c.getStatus()))
            .map(c -> java.time.Instant.parse(c.getLastTransitionTime()))
            .orElse(java.time.Instant.now());
    for (ReleaseBindingSpec.ReadinessGate gate : g) {
      var c = Conditions.find(b.getStatus().conditions, gate.conditionType);
      if (c.isPresent() && Conditions.TRUE.equals(c.get().getStatus())) {
        continue;
      }
      int timeout =
          gate.timeoutSeconds == null ? Gates.DEFAULT_TIMEOUT_SECONDS : gate.timeoutSeconds;
      String what =
          gate.conditionType
              + (gate.module == null ? "" : " (module " + gate.module + ")")
              + c.map(x -> ": " + x.getMessage()).orElse("");
      if (c.isEmpty() && java.time.Instant.now().isAfter(since.plusSeconds(timeout))) {
        timedOut.add(what);
      } else {
        waiting.add(what);
      }
    }
    if (!timedOut.isEmpty()) {
      set(b, GATES_READY, Conditions.FALSE, "GateTimedOut", String.join("; ", timedOut));
      return new GateCheck(false, "Degraded", "no answer from: " + String.join("; ", timedOut));
    }
    if (!waiting.isEmpty()) {
      set(b, GATES_READY, Conditions.FALSE, "WaitingForGates", String.join("; ", waiting));
      return new GateCheck(false, "WaitingForGates", String.join("; ", waiting));
    }
    set(b, GATES_READY, Conditions.TRUE, "Open", g.size() + " gate(s) open");
    return new GateCheck(true, "Open", "");
  }

  /** Module conditions from hook answers (types prefixed with the module's group). */
  private static void setModuleConditions(ReleaseBinding b, List<Hooks.Condition> conditions) {
    for (Hooks.Condition c : conditions) {
      set(b, c.type, c.status == null ? Conditions.FALSE : c.status, c.reason, c.message);
    }
  }

  /**
   * The release with extra environment variables (from modules: resource outputs, dependencies).
   */
  static ComponentRelease withEnv(ComponentRelease release, Map<String, String> vars) {
    if (vars.isEmpty()) {
      return release;
    }
    ComponentRelease copy = io.fabric8.kubernetes.client.utils.Serialization.clone(release);
    var container = copy.getSpec().workload.container;
    List<io.ssp.api.v1alpha1.WorkloadSpec.EnvVar> env =
        new ArrayList<>(container.env == null ? List.of() : container.env);
    vars.forEach((k, v) -> {
      env.removeIf(e -> e.name.equals(k));
      env.add(new io.ssp.api.v1alpha1.WorkloadSpec.EnvVar(k, v));
    });
    container.env = env;
    return copy;
  }

  /** The release the binding's replica set delivers now, or null. */
  private String deliveredRelease(String ns, String name) {
    GenericKubernetesResource current =
        client
            .genericKubernetesResources(OcmObjects.MANIFEST_WORK_REPLICA_SET_CONTEXT)
            .inNamespace(ns)
            .withName(name)
            .get();
    return current == null ? null : annotation(current, Constants.LABEL_RELEASE);
  }

  /**
   * The release with the workload's image replaced (the rebuilt one); the original is untouched.
   */
  static ComponentRelease withImage(ComponentRelease release, String image) {
    ComponentRelease copy = io.fabric8.kubernetes.client.utils.Serialization.clone(release);
    if (copy.getSpec().workload.container == null) {
      copy.getSpec().workload.container = new io.ssp.api.v1alpha1.WorkloadSpec.Container();
    }
    copy.getSpec().workload.container.image = image;
    return copy;
  }

  private void deleteDelivery(String ns, String name) {
    client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_REPLICA_SET_CONTEXT)
        .inNamespace(ns)
        .withName(name)
        .delete();
    client
        .genericKubernetesResources(OcmObjects.PLACEMENT_CONTEXT)
        .inNamespace(ns)
        .withName(name)
        .delete();
  }

  /** Per cluster: its work's health ({@link ClusterHealth}), Unknown when OCM cannot reach it. */
  @SuppressWarnings("unchecked")
  private List<ReleaseBindingStatus.ClusterState> clusterStates(String ns, String name) {
    List<ReleaseBindingStatus.ClusterState> out = new ArrayList<>();
    for (GenericKubernetesResource w :
        client
            .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
            .inAnyNamespace()
            .withLabel("work.open-cluster-management.io/manifestworkreplicaset", ns + "." + name)
            .list()
            .getItems()) {
      ReleaseBindingStatus.ClusterState s = new ReleaseBindingStatus.ClusterState();
      s.name = w.getMetadata().getNamespace();
      Map<String, Object> st =
          (Map<String, Object>) w.getAdditionalProperties().getOrDefault("status", Map.of());
      ClusterHealth.evaluate(s, st, reachable(s.name));
      out.add(s);
    }
    return mergeByCluster(out);
  }

  static final int HISTORY = 20;

  /**
   * Appends the release when it differs from the last one run; keeps the newest {@link #HISTORY}.
   */
  static void recordHistory(ReleaseBindingStatus status, String release, java.time.Instant now) {
    if (status.history == null) {
      status.history = new ArrayList<>();
    }
    if (!status.history.isEmpty() && release.equals(status.history.getLast().release)) {
      return;
    }
    status.history.add(
        new ReleaseBindingStatus.HistoryEntry(
            release, now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()));
    while (status.history.size() > HISTORY) {
      status.history.removeFirst();
    }
  }

  /** Worst first: a cluster with two works is as healthy as its worse one. */
  private static final List<String> SEVERITY =
      List.of(
          ClusterHealth.UNKNOWN,
          ClusterHealth.NOT_APPLIED,
          ClusterHealth.DEGRADED,
          ClusterHealth.PROGRESSING,
          ClusterHealth.AVAILABLE);

  /**
   * One entry per cluster. OCM 1.4.0's replica set controller can create two works for one cluster
   * under load (fixed upstream after the release, ocm#1781); both apply the same objects, so the
   * cluster is reported once, with the worse state.
   */
  static List<ReleaseBindingStatus.ClusterState> mergeByCluster(
      List<ReleaseBindingStatus.ClusterState> states) {
    java.util.Map<String, ReleaseBindingStatus.ClusterState> byCluster = new java.util.TreeMap<>();
    java.util.Map<String, Integer> works = new java.util.HashMap<>();
    for (ReleaseBindingStatus.ClusterState s : states) {
      works.merge(s.name, 1, Integer::sum);
      ReleaseBindingStatus.ClusterState current = byCluster.get(s.name);
      if (current == null || SEVERITY.indexOf(s.state) < SEVERITY.indexOf(current.state)) {
        byCluster.put(s.name, s);
      }
    }
    byCluster.forEach((name, s) -> {
      if (works.get(name) > 1) {
        s.message =
            (s.message == null ? "" : s.message + " ")
                + "("
                + works.get(name)
                + " works for this cluster: OCM duplicate)";
      }
    });
    return new ArrayList<>(byCluster.values());
  }

  /** OCM's ManagedClusterConditionAvailable; false when the cluster's agent stopped reporting. */
  @SuppressWarnings("unchecked")
  private boolean reachable(String cluster) {
    GenericKubernetesResource mc =
        client
            .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT)
            .withName(cluster)
            .get();
    if (mc == null || !(mc.getAdditionalProperties().get("status") instanceof Map<?, ?> st)) {
      return false;
    }
    for (Object o :
        (List<Object>) ((Map<String, Object>) st).getOrDefault("conditions", List.of())) {
      Map<String, Object> c = (Map<String, Object>) o;
      if ("ManagedClusterConditionAvailable".equals(c.get("type"))) {
        return "True".equals(c.get("status"));
      }
    }
    return false;
  }

  /**
   * "payments-dv Degraded: ...; shared-te Unknown: ..." for the clusters that are not available.
   */
  static String byState(List<ReleaseBindingStatus.ClusterState> clusters) {
    List<String> parts = new ArrayList<>();
    for (ReleaseBindingStatus.ClusterState c : clusters) {
      if (!ClusterHealth.AVAILABLE.equals(c.state)) {
        parts.add(c.name + " " + c.state + (c.message == null ? "" : ": " + c.message));
      }
    }
    return parts.isEmpty() ? "waiting for the clusters to report" : String.join("; ", parts);
  }

  private static Map<?, ?> summary(GenericKubernetesResource mwrs) {
    if (mwrs != null
        && mwrs.getAdditionalProperties().get("status") instanceof Map<?, ?> st
        && st.get("summary") instanceof Map<?, ?> sum) {
      return sum;
    }
    return Map.of();
  }

  private static long number(Map<?, ?> m, String key) {
    return m.get(key) instanceof Number n ? n.longValue() : 0;
  }

  private static String annotation(GenericKubernetesResource r, String key) {
    Map<String, String> a = r.getMetadata().getAnnotations();
    return a == null ? null : a.get(key);
  }

  private UpdateControl<ReleaseBinding> failed(
      ReleaseBinding b, String type, String reason, String message) {
    set(b, type, Conditions.FALSE, reason, message);
    set(b, Conditions.READY, Conditions.FALSE, reason, message);
    return UpdateControl.patchStatus(b).rescheduleAfter(Duration.ofSeconds(30));
  }

  private static void set(
      ReleaseBinding b, String type, String status, String reason, String message) {
    Conditions.set(
        b.getStatus().conditions,
        type,
        status,
        reason,
        Objects.toString(message, ""),
        b.getMetadata().getGeneration());
  }
}
