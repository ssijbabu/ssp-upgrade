package io.ssp.core.application;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.Namespace;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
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
import io.ssp.api.v1alpha1.ApplicationStatus;
import io.ssp.api.v1alpha1.ApplicationType;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.sdk.Apply;
import io.ssp.sdk.OcmObjects;
import io.ssp.template.ApplicationRenderer;
import io.ssp.template.Budget;
import io.ssp.template.TemplateException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.jboss.logging.Logger;

/**
 * Onboards an {@link Application} (plan week 6):
 *
 * <ol>
 *   <li>the hub namespace {@code app-<name>}, and a RoleBinding from the owner's groups to the
 *       {@code ssp-application-team} ClusterRole;
 *   <li>a {@code ManagedClusterSetBinding} for each allowed cluster set (only SSP may bind sets);
 *   <li>a platform {@code Placement} over those sets, and on each selected cluster the {@code
 *       ns-<name>} {@code ManifestWork}, rendered from the {@link ApplicationType}: the namespace
 *       {@code <name>}, the executor {@code ssp-app-<name>}, its Role, quota, limits and network
 *       policies.
 * </ol>
 *
 * Deleting the application is refused while it has release bindings; then the works, the set
 * bindings and the hub namespace are removed.
 */
@ControllerConfiguration(name = "application")
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = {"applicationtypes", "releasebindings"},
    verbs = {"get", "list", "watch"})
@RBACRule(apiGroups = "", resources = "namespaces", verbs = RBACRule.ALL)
@RBACRule(apiGroups = "rbac.authorization.k8s.io", resources = "rolebindings", verbs = RBACRule.ALL)
// Binding the team ClusterRole needs "bind" on it (SSP does not hold the team's permissions).
@RBACRule(
    apiGroups = "rbac.authorization.k8s.io",
    resources = "clusterroles",
    // One rule for both names: the operator SDK keeps only one rule per group, resource and verb.
    resourceNames = {Constants.APPLICATION_TEAM_ROLE, FluxObjects.ROLE},
    verbs = "bind")
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = {"managedclustersetbindings", "placements"},
    verbs = RBACRule.ALL)
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = "managedclustersets/bind",
    verbs = "create")
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = {"managedclustersets", "managedclusters", "placementdecisions"},
    verbs = {"get", "list", "watch"})
// Explicit verbs: "*" would include execute-as (any executor).
@RBACRule(
    apiGroups = "work.open-cluster-management.io",
    resources = "manifestworks",
    verbs = {"get", "list", "watch", "create", "update", "patch", "delete"})
// Release delivery (plan week 7) writes ManifestWorkReplicaSets in app-* namespaces; the hub's
// admission policy allows only SSP to, with the executor ssp-app-<application>. A replica set's
// works are created by OCM's controller, so OCM's execute-as check does not apply to them.
@RBACRule(
    apiGroups = "work.open-cluster-management.io",
    resources = "manifestworkreplicasets",
    verbs = {"get", "list", "watch", "create", "update", "patch", "delete"})
// Flux for the application's repository (plan week 7).
@RBACRule(
    apiGroups = {"source.toolkit.fluxcd.io", "kustomize.toolkit.fluxcd.io"},
    resources = {"gitrepositories", "kustomizations"},
    verbs = {"get", "list", "watch", "create", "update", "patch", "delete"})
@RBACRule(
    apiGroups = "",
    resources = "serviceaccounts",
    verbs = {"get", "list", "watch", "create", "update", "patch", "delete"})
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
public class ApplicationReconciler implements Reconciler<Application>, Cleaner<Application> {

  static {
    // Flux kinds are written by explicit resource definition, not API discovery.
    io.ssp.sdk.Apply.resolver(FluxObjects::contextFor);
  }

  static final String FIELD_MANAGER = "ssp-application-controller";
  static final Duration RECHECK_WHILE_CHANGING = Duration.ofSeconds(20);
  static final Duration RECHECK_WHEN_STABLE = Duration.ofMinutes(10);

  /** A work whose cluster never confirms its removal is released after this long. */
  static final Duration WORK_RELEASE_TIMEOUT = Duration.ofMinutes(5);

  /** app-<name> must fit in a namespace name (63 characters). */
  static final int MAX_NAME = 63 - Constants.APPLICATION_NAMESPACE_PREFIX.length();

  static final GroupVersionKind MANIFEST_WORK =
      new GroupVersionKind("work.open-cluster-management.io", "v1", "ManifestWork");
  static final GroupVersionKind PLACEMENT_DECISION =
      new GroupVersionKind("cluster.open-cluster-management.io", "v1beta1", "PlacementDecision");

  private static final Logger LOG = Logger.getLogger(ApplicationReconciler.class);

  private final KubernetesClient client;
  private final Apply apply;
  private final ApplicationRenderer renderer = new ApplicationRenderer();

  @jakarta.inject.Inject
  public ApplicationReconciler(KubernetesClient client) {
    this(client, Apply.serverSide(FIELD_MANAGER));
  }

  ApplicationReconciler(KubernetesClient client, Apply apply) {
    this.client = client;
    this.apply = apply;
  }

  @Override
  public List<EventSource<?, Application>> prepareEventSources(
      EventSourceContext<Application> context) {
    var works =
        InformerEventSourceConfiguration.from(MANIFEST_WORK, Application.class)
            .withName("namespace-works")
            .withLabelSelector(Constants.LABEL_APPLICATION)
            .withSecondaryToPrimaryMapper((GenericKubernetesResource r) -> {
              String app = r.getMetadata().getLabels().get(Constants.LABEL_APPLICATION);
              return app == null ? Set.of() : Set.of(new ResourceID(app));
            })
            .build();
    var decisions =
        InformerEventSourceConfiguration.from(PLACEMENT_DECISION, Application.class)
            .withName("namespace-placement-decisions")
            .withLabelSelector(
                "cluster.open-cluster-management.io/placement="
                    + ApplicationObjects.NAMESPACE_PLACEMENT)
            .withSecondaryToPrimaryMapper((GenericKubernetesResource r) -> {
              String ns = r.getMetadata().getNamespace();
              return ns != null && ns.startsWith(Constants.APPLICATION_NAMESPACE_PREFIX)
                  ? Set.of(
                      new ResourceID(ns.substring(Constants.APPLICATION_NAMESPACE_PREFIX.length())))
                  : Set.of();
            })
            .build();
    var kustomizations =
        InformerEventSourceConfiguration.from(
                new GroupVersionKind("kustomize.toolkit.fluxcd.io", "v1", "Kustomization"),
                Application.class)
            .withName("application-kustomizations")
            .withLabelSelector(Constants.LABEL_APPLICATION)
            .withSecondaryToPrimaryMapper((GenericKubernetesResource r) ->
                Set.of(
                    new ResourceID(r.getMetadata().getLabels().get(Constants.LABEL_APPLICATION))))
            .build();
    return List.of(
        new InformerEventSource<>(works, context),
        new InformerEventSource<>(decisions, context),
        new InformerEventSource<>(kustomizations, context));
  }

  @Override
  public UpdateControl<Application> reconcile(Application app, Context<Application> context) {
    String name = app.getMetadata().getName();
    String ns = ApplicationObjects.namespace(name);
    ApplicationStatus status = app.getStatus() == null ? new ApplicationStatus() : app.getStatus();
    app.setStatus(status);
    status.namespace = ns;
    Long generation = app.getMetadata().getGeneration();

    if (name.length() > MAX_NAME) {
      return failed(
          app,
          Conditions.NAMESPACE_READY,
          "NameTooLong",
          "the name may have at most "
              + MAX_NAME
              + " characters: app-<name> must be a namespace name");
    }
    // 1. Hub namespace and the team's access.
    Namespace existing = client.namespaces().withName(ns).get();
    if (existing != null
        && !name.equals(label(existing.getMetadata().getLabels(), Constants.LABEL_APPLICATION))) {
      return failed(
          app,
          Conditions.NAMESPACE_READY,
          "NamespaceTaken",
          "namespace " + ns + " exists and does not belong to this application");
    }
    apply.apply(client, ApplicationObjects.hubNamespace(app));
    RoleBinding team = ApplicationObjects.teamBinding(app);
    if (team != null) {
      apply.apply(client, team);
    } else {
      client
          .rbac()
          .roleBindings()
          .inNamespace(ns)
          .withName(ApplicationObjects.TEAM_BINDING)
          .delete();
    }
    set(
        app,
        Conditions.NAMESPACE_READY,
        Conditions.TRUE,
        "Created",
        ns + (team == null ? " (no owner groups: nobody else may write it)" : ""));

    repository(app);

    // 2. Cluster set bindings.
    List<String> problems = new ArrayList<>();
    List<String> sets = validSets(app, problems);
    List<String> bound = new ArrayList<>();
    for (String set : sets) {
      if (client
              .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_SET_CONTEXT)
              .withName(set)
              .get()
          == null) {
        problems.add("cluster set " + set + " does not exist");
        continue;
      }
      apply.apply(client, ApplicationObjects.setBinding(app, set));
      bound.add(set);
    }
    for (GenericKubernetesResource b :
        client
            .genericKubernetesResources(OcmObjects.SET_BINDING_CONTEXT)
            .inNamespace(ns)
            .withLabel(Constants.LABEL_MANAGED, "true")
            .list()
            .getItems()) {
      if (!bound.contains(b.getMetadata().getName())) {
        LOG.infof(
            "application %s: removing cluster set binding %s", name, b.getMetadata().getName());
        client
            .genericKubernetesResources(OcmObjects.SET_BINDING_CONTEXT)
            .inNamespace(ns)
            .withName(b.getMetadata().getName())
            .delete();
      }
    }
    status.boundClusterSets = bound;
    set(
        app,
        Conditions.CLUSTER_SETS_BOUND,
        problems.isEmpty() ? Conditions.TRUE : Conditions.FALSE,
        problems.isEmpty() ? "Bound" : "InvalidClusterSets",
        problems.isEmpty()
            ? (bound.isEmpty() ? "no cluster sets" : String.join(", ", bound))
            : String.join("; ", problems));

    // 3. The namespace on each selected cluster.
    apply.apply(client, ApplicationObjects.namespacePlacement(app, bound));
    ApplicationType type =
        client.resources(ApplicationType.class).withName(app.getSpec().type).get();
    if (type == null) {
      set(
          app,
          Conditions.NAMESPACES_RENDERED,
          Conditions.FALSE,
          "ApplicationTypeNotFound",
          "ApplicationType " + app.getSpec().type + " not found");
      return done(app, generation, RECHECK_WHILE_CHANGING);
    }
    Set<String> clusters = bound.isEmpty() ? Set.of() : selectedClusters(ns);
    Budget budget = Budget.defaults();
    List<String> pending = new ArrayList<>();
    List<String> failures = new ArrayList<>();
    for (String cluster : clusters) {
      try {
        List<ObjectNode> manifests =
            renderer.render(
                new ApplicationRenderer.Input(
                    name,
                    app.getSpec().owner.team,
                    environmentOf(cluster),
                    cluster,
                    app.getSpec().type,
                    type.getSpec(),
                    null),
                budget);
        apply.apply(client, ApplicationObjects.namespaceWork(app, cluster, manifests));
      } catch (TemplateException e) {
        failures.add(e.getMessage());
        break; // The same type fails the same way on every cluster.
      }
      GenericKubernetesResource work =
          works(name).stream()
              .filter(w -> cluster.equals(w.getMetadata().getNamespace()))
              .findFirst()
              .orElse(null);
      if (!workAvailable(work)) {
        pending.add(cluster);
      }
    }
    // Clusters no longer selected: remove their works.
    for (GenericKubernetesResource w : works(name)) {
      if (!clusters.contains(w.getMetadata().getNamespace())
          && w.getMetadata().getDeletionTimestamp() == null) {
        LOG.infof(
            "application %s: removing %s from cluster %s",
            name, w.getMetadata().getName(), w.getMetadata().getNamespace());
        client
            .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
            .inNamespace(w.getMetadata().getNamespace())
            .withName(w.getMetadata().getName())
            .delete();
      }
    }
    status.clusters = new ArrayList<>(new TreeSet<>(clusters));
    if (!failures.isEmpty()) {
      set(
          app,
          Conditions.NAMESPACES_RENDERED,
          Conditions.FALSE,
          "RenderFailed",
          failures.getFirst());
    } else if (!pending.isEmpty()) {
      set(
          app,
          Conditions.NAMESPACES_RENDERED,
          Conditions.FALSE,
          "Applying",
          "waiting for " + String.join(", ", new TreeSet<>(pending)));
    } else {
      set(
          app,
          Conditions.NAMESPACES_RENDERED,
          Conditions.TRUE,
          "Available",
          clusters.isEmpty()
              ? "no clusters selected"
              : "on " + String.join(", ", new TreeSet<>(clusters)));
    }
    boolean ready = problems.isEmpty() && failures.isEmpty() && pending.isEmpty();
    return done(app, generation, ready ? RECHECK_WHEN_STABLE : RECHECK_WHILE_CHANGING);
  }

  @Override
  public DeleteControl cleanup(Application app, Context<Application> context) {
    String name = app.getMetadata().getName();
    String ns = ApplicationObjects.namespace(name);
    List<String> bindings =
        client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems().stream()
            .map(b -> b.getMetadata().getName())
            .sorted()
            .toList();
    if (!bindings.isEmpty()) {
      deleting(
          app,
          "Waiting: release bindings still exist in " + ns + ": " + String.join(", ", bindings));
      return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofMinutes(1));
    }
    List<GenericKubernetesResource> works = works(name);
    if (!works.isEmpty()) {
      for (GenericKubernetesResource w : works) {
        var ref =
            client
                .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
                .inNamespace(w.getMetadata().getNamespace())
                .withName(w.getMetadata().getName());
        if (w.getMetadata().getDeletionTimestamp() == null) {
          LOG.infof(
              "application %s: deleting %s on cluster %s",
              name, w.getMetadata().getName(), w.getMetadata().getNamespace());
          ref.delete();
        } else if (Instant.parse(w.getMetadata().getDeletionTimestamp())
            .plus(WORK_RELEASE_TIMEOUT)
            .isBefore(Instant.now())) {
          LOG.warnf(
              "application %s: cluster %s did not confirm removing %s in %s; releasing it",
              name,
              w.getMetadata().getNamespace(),
              w.getMetadata().getName(),
              WORK_RELEASE_TIMEOUT);
          ref.edit(r -> {
            r.getMetadata().getFinalizers().remove(OcmObjects.MANIFEST_WORK_FINALIZER);
            return r;
          });
        }
      }
      deleting(app, "Removing the namespace from " + works.size() + " cluster(s)");
      return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofSeconds(5));
    }
    var hubNs = client.namespaces().withName(ns);
    Namespace current = hubNs.get();
    if (current != null
        && name.equals(label(current.getMetadata().getLabels(), Constants.LABEL_APPLICATION))) {
      if (current.getMetadata().getDeletionTimestamp() == null) {
        LOG.infof("application %s: deleting namespace %s", name, ns);
        // The set bindings and the placement go with the namespace.
        hubNs.delete();
      }
      deleting(app, "Deleting namespace " + ns);
      return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofSeconds(5));
    }
    return DeleteControl.defaultDelete();
  }

  /**
   * The application's GitRepository with its Git host's credentials (ADR-015): the host is found by
   * URL (or spec.repository.host); a host with a Secret of username and password, or a GitHub App,
   * gets them copied into the application's namespace for Flux. Hosts that need nothing (the local
   * Gitea's public repositories) or use workload identity get no Secret.
   */
  private void gitSource(Application app) {
    var r = app.getSpec().repository;
    String ns = ApplicationObjects.namespace(app.getMetadata().getName());
    io.ssp.api.git.GitHost host = null;
    try {
      var hosts =
          new io.ssp.sdk.git.GitHosts(
              client.resources(io.ssp.api.git.GitHost.class).list().getItems(), null);
      host =
          hosts.forUrl(r.url, r.branch, r.host).flatMap(ref -> hosts.host(ref.host())).orElse(null);
    } catch (io.fabric8.kubernetes.client.KubernetesClientException e) {
      // No GitHost kind yet (a hub before ADR-015): anonymous, as before.
    }
    java.util.Map<String, String> data = host == null ? null : fluxSecret(host);
    if (data != null) {
      apply.apply(
          client,
          new io.fabric8.kubernetes.api.model.SecretBuilder()
              .withNewMetadata()
              .withName(FluxObjects.AUTH_SECRET)
              .withNamespace(ns)
              .withLabels(ApplicationObjects.labels(app))
              .endMetadata()
              .withData(data)
              .build());
    } else {
      client.secrets().inNamespace(ns).withName(FluxObjects.AUTH_SECRET).delete();
    }
    apply.apply(client, FluxObjects.gitRepository(app, host, data != null));
  }

  /** Flux's keys for a host's credentials, or null when Flux reads without a Secret. */
  java.util.Map<String, String> fluxSecret(io.ssp.api.git.GitHost host) {
    var auth = host.getSpec().auth;
    if (auth == null) {
      return null;
    }
    String ref =
        auth.githubApp != null
            ? auth.githubApp.secretRef.name
            : auth.secretRef == null ? null : auth.secretRef.name;
    if (ref == null || auth.workloadIdentity != null) {
      return null;
    }
    io.fabric8.kubernetes.api.model.Secret s =
        client
            .secrets()
            .inNamespace(io.ssp.core.modules.Installer.SYSTEM_NAMESPACE)
            .withName(ref)
            .get();
    if (s == null || s.getData() == null) {
      return null;
    }
    java.util.Map<String, String> d = s.getData();
    java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
    java.util.Base64.Encoder enc = java.util.Base64.getEncoder();
    if (auth.githubApp != null) {
      if (!d.containsKey("githubAppPrivateKey")) {
        return null;
      }
      out.put("githubAppID", enc.encodeToString(String.valueOf(auth.githubApp.appId).getBytes()));
      out.put(
          "githubAppInstallationID",
          enc.encodeToString(String.valueOf(auth.githubApp.installationId).getBytes()));
      out.put("githubAppPrivateKey", d.get("githubAppPrivateKey"));
      return out;
    }
    // Basic auth for Flux only when the Secret says so; a token alone is the provider's.
    if (!d.containsKey("password")) {
      return null;
    }
    out.put("username", d.getOrDefault("username", enc.encodeToString("git".getBytes())));
    out.put("password", d.get("password"));
    return out;
  }

  /** Flux for the application's own repository, or none when it names none. */
  private void repository(Application app) {
    String ns = ApplicationObjects.namespace(app.getMetadata().getName());
    var kustomizations =
        client.genericKubernetesResources(FluxObjects.KUSTOMIZATION_CONTEXT).inNamespace(ns);
    List<GenericKubernetesResource> existing =
        kustomizations
            .withLabel(Constants.LABEL_APPLICATION, app.getMetadata().getName())
            .list()
            .getItems();
    if (app.getSpec().repository == null || app.getSpec().repository.url == null) {
      existing.forEach(k -> kustomizations.withName(k.getMetadata().getName()).delete());
      client
          .genericKubernetesResources(FluxObjects.GIT_REPOSITORY_CONTEXT)
          .inNamespace(ns)
          .withName(FluxObjects.NAME)
          .delete();
      set(
          app,
          Conditions.REPOSITORY_CONNECTED,
          Conditions.TRUE,
          "NoRepository",
          "the application names no repository");
      return;
    }
    apply.apply(client, FluxObjects.serviceAccount(app));
    apply.apply(client, FluxObjects.roleBinding(app));
    gitSource(app);
    List<String> environments =
        client.resources(io.ssp.api.v1alpha1.Environment.class).list().getItems().stream()
            .map(e -> e.getMetadata().getName())
            .sorted()
            .toList();
    List<GenericKubernetesResource> desired = FluxObjects.kustomizations(app, environments);
    Set<String> names = new java.util.HashSet<>();
    for (GenericKubernetesResource k : desired) {
      apply.apply(client, k);
      names.add(k.getMetadata().getName());
    }
    // Environments that went away, and the single Kustomization of plan weeks 7 and 8. Pruning is
    // turned off first: the objects stay, and the Kustomizations that replace it take them over.
    for (GenericKubernetesResource k : existing) {
      if (!names.contains(k.getMetadata().getName())) {
        var ref = kustomizations.withName(k.getMetadata().getName());
        ref.edit(old -> {
          @SuppressWarnings("unchecked")
          Map<String, Object> spec =
              (Map<String, Object>) old.getAdditionalProperties().get("spec");
          spec.put("prune", false);
          return old;
        });
        ref.delete();
      }
    }

    List<String> problems = new ArrayList<>();
    boolean pending = false;
    for (String name : new TreeSet<>(names)) {
      GenericKubernetesResource kustomization = kustomizations.withName(name).get();
      String[] ready = FluxObjects.ready(kustomization);
      if (ready == null) {
        pending = true;
      } else if (FluxObjects.reapplying(kustomization, ready)) {
        continue;
      } else if (FluxObjects.pathMissing(ready[1])) {
        // The folder's last file was removed: Flux reports the path missing and prunes nothing.
        // SSP prunes what the folder held (plan week 25 finding).
        pruneRemovedFolder(kustomization);
      } else if (!"True".equals(ready[0])) {
        problems.add(name + ": " + ready[1]);
      }
    }
    // Shown, not required for Ready: a broken file in the team's repository does not undo
    // onboarding.
    String url = app.getSpec().repository.url;
    if (!problems.isEmpty()) {
      set(
          app,
          Conditions.REPOSITORY_CONNECTED,
          Conditions.FALSE,
          "NotApplied",
          url + ": " + String.join("; ", problems));
    } else if (pending) {
      set(
          app,
          Conditions.REPOSITORY_CONNECTED,
          Conditions.FALSE,
          "Pending",
          url + ": waiting for Flux");
    } else {
      set(
          app,
          Conditions.REPOSITORY_CONNECTED,
          Conditions.TRUE,
          "Applied",
          url + ": components and bindings of " + String.join(", ", environments) + " applied");
    }
  }

  /** The application's cluster sets that are valid names, without repeats. */
  static List<String> validSets(Application app, List<String> problems) {
    Set<String> out = new LinkedHashSet<>();
    for (String s : app.getSpec().clusterSets) {
      if (s == null || !s.matches("^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?$")) {
        problems.add("\"" + s + "\" is not a valid cluster set name");
      } else if (!out.add(s)) {
        problems.add("cluster set " + s + " is listed twice");
      }
    }
    return new ArrayList<>(out);
  }

  private Set<String> selectedClusters(String ns) {
    Set<String> out = new TreeSet<>();
    for (GenericKubernetesResource d :
        client
            .genericKubernetesResources(OcmObjects.PLACEMENT_DECISION_CONTEXT)
            .inNamespace(ns)
            .withLabel(
                "cluster.open-cluster-management.io/placement",
                ApplicationObjects.NAMESPACE_PLACEMENT)
            .list()
            .getItems()) {
      if (d.getAdditionalProperties().get("status") instanceof Map<?, ?> st
          && st.get("decisions") instanceof List<?> list) {
        for (Object o : list) {
          if (o instanceof Map<?, ?> m && m.get("clusterName") instanceof String c) {
            out.add(c);
          }
        }
      }
    }
    return out;
  }

  private String environmentOf(String cluster) {
    GenericKubernetesResource mc =
        client
            .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT)
            .withName(cluster)
            .get();
    String env =
        mc == null ? null : label(mc.getMetadata().getLabels(), Constants.LABEL_ENVIRONMENT);
    return env == null ? "" : env;
  }

  private List<GenericKubernetesResource> works(String application) {
    return client
        .genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT)
        .inAnyNamespace()
        .withLabel(Constants.LABEL_APPLICATION, application)
        .list()
        .getItems()
        .stream()
        .filter(
            w -> ApplicationObjects.namespaceWork(application).equals(w.getMetadata().getName()))
        .toList();
  }

  @SuppressWarnings("unchecked")
  static boolean workAvailable(GenericKubernetesResource work) {
    if (work == null
        || !(work.getAdditionalProperties().get("status") instanceof Map<?, ?> st)
        || !(st.get("conditions") instanceof List<?> conds)) {
      return false;
    }
    boolean applied = false;
    boolean available = false;
    for (Object o : conds) {
      if (o instanceof Map<?, ?> c) {
        Object gen = c.get("observedGeneration");
        boolean current =
            gen == null
                || Objects.equals(((Number) gen).longValue(), work.getMetadata().getGeneration());
        applied |= "Applied".equals(c.get("type")) && "True".equals(c.get("status")) && current;
        available |= "Available".equals(c.get("type")) && "True".equals(c.get("status")) && current;
      }
    }
    return applied && available;
  }

  private UpdateControl<Application> done(Application app, Long generation, Duration next) {
    var conds = app.getStatus().conditions;
    boolean ready =
        Conditions.isTrue(conds, Conditions.NAMESPACE_READY)
            && Conditions.isTrue(conds, Conditions.CLUSTER_SETS_BOUND)
            && Conditions.isTrue(conds, Conditions.NAMESPACES_RENDERED);
    String why =
        ready
            ? "onboarded"
            : conds.stream()
                .filter(c ->
                    !Conditions.READY.equals(c.getType()) && !Conditions.TRUE.equals(c.getStatus()))
                .map(c -> c.getType() + ": " + c.getMessage())
                .findFirst()
                .orElse("not ready");
    set(
        app,
        Conditions.READY,
        ready ? Conditions.TRUE : Conditions.FALSE,
        ready ? "Onboarded" : "NotReady",
        why);
    app.getStatus().observedGeneration = generation;
    return UpdateControl.patchStatus(app).rescheduleAfter(next);
  }

  private UpdateControl<Application> failed(
      Application app, String type, String reason, String message) {
    set(app, type, Conditions.FALSE, reason, message);
    return done(app, app.getMetadata().getGeneration(), Duration.ofMinutes(1));
  }

  private void deleting(Application app, String message) {
    try {
      ApplicationStatus s = app.getStatus() == null ? new ApplicationStatus() : app.getStatus();
      app.setStatus(s);
      set(app, Conditions.READY, Conditions.FALSE, "Deleting", message);
      client.resource(app).patchStatus();
    } catch (RuntimeException e) {
      LOG.debugf(
          "could not write deletion status of %s: %s", app.getMetadata().getName(), e.getMessage());
    }
  }

  private static void set(
      Application app, String type, String status, String reason, String message) {
    Conditions.set(
        app.getStatus().conditions,
        type,
        status,
        reason,
        message,
        app.getMetadata().getGeneration());
  }

  private static String label(Map<String, String> labels, String key) {
    return labels == null ? null : labels.get(key);
  }

  /**
   * Deletes the SSP objects a Kustomization's inventory still lists after its folder was removed
   * from Git. Only ssp.io kinds in the Kustomization's own namespace.
   */
  @SuppressWarnings("unchecked")
  private void pruneRemovedFolder(GenericKubernetesResource kustomization) {
    Object status = kustomization.getAdditionalProperties().get("status");
    if (!(status instanceof Map<?, ?> st) || !(st.get("inventory") instanceof Map<?, ?> inv)) {
      return;
    }
    String ns = kustomization.getMetadata().getNamespace();
    for (Object e : (List<Object>) ((Map<String, Object>) inv).getOrDefault("entries", List.of())) {
      // Flux inventory ids: <namespace>_<name>_<group>_<kind>
      String id = String.valueOf(((Map<String, Object>) e).get("id"));
      String[] p = id.split("_");
      if (p.length != 4 || !ns.equals(p[0]) || !"ssp.io".equals(p[2])) {
        continue;
      }
      String kind = p[3];
      String plural = kind.toLowerCase(java.util.Locale.ROOT) + "s";
      var context =
          new io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext.Builder()
              .withGroup("ssp.io")
              .withVersion("v1alpha1")
              .withKind(kind)
              .withPlural(plural)
              .withNamespaced(true)
              .build();
      var obj = client.genericKubernetesResources(context).inNamespace(ns).withName(p[1]);
      if (obj.get() != null) {
        LOG.infof("pruning %s %s/%s: its folder was removed from Git", kind, ns, p[1]);
        obj.delete();
      }
    }
  }
}
