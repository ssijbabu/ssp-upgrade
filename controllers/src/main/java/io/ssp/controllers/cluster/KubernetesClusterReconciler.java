package io.ssp.controllers.cluster;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.Namespace;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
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
import io.ssp.api.v1alpha1.ClusterType;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.KubernetesCluster;
import io.ssp.api.v1alpha1.ObjectRef;
import io.ssp.api.v1alpha1.Phase;
import io.ssp.controllers.identity.IdentityObjects;
import io.ssp.controllers.provider.CapiClusterStatus;
import io.ssp.controllers.provider.CapiObjects;
import io.ssp.controllers.provider.ClusterProvider;
import io.ssp.controllers.provider.NotYetSupportedProvider.UnsupportedProviderException;
import io.ssp.controllers.provider.ProviderRegistry;
import io.ssp.controllers.provider.SupervisorClients;
import io.ssp.controllers.registration.ApplicationPlacements;
import io.ssp.controllers.registration.OcmObjects;
import io.ssp.controllers.registration.RegistrationStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jboss.logging.Logger;

/**
 * Turns a {@link KubernetesCluster} into a Cluster API cluster and reports its status.
 *
 * <p>Each cluster gets a namespace with the same name, holding the Cluster API {@code Cluster} of
 * the same name. SSP then creates the {@code ManagedCluster} of that name; OCM's {@code
 * ClusterImporter} matches it to the Cluster API cluster ({@code <name>/<name>}) and installs the
 * klusterlet. The cluster is Ready when it is available in OCM and its type's add-ons are healthy.
 */
@ControllerConfiguration(name = "kubernetescluster")
// Each cluster's SPIRE server gets a downstream entry on the hub (plan week 11).
@RBACRule(apiGroups = "spire.spiffe.io", resources = "clusterstaticentries", verbs = RBACRule.ALL)
@RBACRule(
    apiGroups = Constants.GROUP,
    resources = "clustertypes",
    verbs = {"get", "list", "watch"})
@RBACRule(apiGroups = "cluster.x-k8s.io", resources = "clusters", verbs = RBACRule.ALL)
@RBACRule(
    apiGroups = "cluster.x-k8s.io",
    resources = "machines",
    verbs = {"get", "list", "watch"})
@RBACRule(
    apiGroups = "addons.cluster.x-k8s.io",
    resources = "clusterresourcesets",
    verbs = RBACRule.ALL)
@RBACRule(
    apiGroups = "",
    resources = {"namespaces", "configmaps"},
    verbs = RBACRule.ALL)
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = {"managedclusters", "managedclustersets"},
    verbs = RBACRule.ALL)
// Setting a cluster's set label and accepting it are separate permissions in OCM.
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = "managedclustersets/join",
    verbs = "create")
@RBACRule(
    apiGroups = "register.open-cluster-management.io",
    resources = "managedclusters/accept",
    verbs = "update")
@RBACRule(
    apiGroups = "cluster.open-cluster-management.io",
    resources = "placementdecisions",
    verbs = {"get", "list", "watch"})
// Only to release ManifestWorks of a cluster that no longer exists.
@RBACRule(
    apiGroups = "work.open-cluster-management.io",
    resources = "manifestworks",
    verbs = {"get", "list", "patch", "update"})
@RBACRule(
    apiGroups = "addon.open-cluster-management.io",
    resources = "managedclusteraddons",
    verbs = {"get", "list", "watch"})
// To grant OCM's importer read access to one kubeconfig Secret, SSP must hold that access itself.
@RBACRule(
    apiGroups = "rbac.authorization.k8s.io",
    resources = {"roles", "rolebindings"},
    verbs = RBACRule.ALL)
@RBACRule(apiGroups = "", resources = "secrets", verbs = "get")
@RBACRule(
    apiGroups = {"", "events.k8s.io"},
    resources = "events",
    verbs = {"create", "patch"})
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
public class KubernetesClusterReconciler
    implements Reconciler<KubernetesCluster>, Cleaner<KubernetesCluster> {

  static final String FIELD_MANAGER = "ssp-cluster-controller";
  static final String CAPI_EVENTS = "capi-clusters";
  static final GroupVersionKind CAPI_CLUSTER =
      new GroupVersionKind("cluster.x-k8s.io", "v1beta2", CapiObjects.CLUSTER_KIND);
  static final ResourceDefinitionContext CAPI_CLUSTER_CONTEXT = CapiObjects.CLUSTER_CONTEXT;
  static final GroupVersionKind MANAGED_CLUSTER =
      new GroupVersionKind("cluster.open-cluster-management.io", "v1", OcmObjects.MANAGED_CLUSTER);
  static final GroupVersionKind MANAGED_CLUSTER_ADDON =
      new GroupVersionKind("addon.open-cluster-management.io", "v1alpha1", "ManagedClusterAddOn");

  /** How often to look again while a cluster is changing, in case an event is missed. */
  static final Duration RECHECK_WHILE_CHANGING = Duration.ofSeconds(30);

  static final Duration RECHECK_WHEN_STABLE = Duration.ofMinutes(10);

  private static final Logger LOG = Logger.getLogger(KubernetesClusterReconciler.class);

  private final KubernetesClient client;
  private final ProviderRegistry providers;
  private final Apply apply;

  /** The stack's SPIFFE trust domain ({@code ssp.identity.trust-domain}). */
  private final String trustDomain;

  private volatile boolean spireMissingLogged;

  /** vSphere Supervisors (VKS): where remote providers' Cluster API objects live. */
  private final SupervisorClients supervisors;

  @jakarta.inject.Inject
  public KubernetesClusterReconciler(
      KubernetesClient client,
      ProviderRegistry providers,
      @org.eclipse.microprofile.config.inject.ConfigProperty(
              name = "ssp.identity.trust-domain",
              defaultValue = "np.ssp.internal")
          String trustDomain) {
    this(client, providers, Apply.serverSide(FIELD_MANAGER), trustDomain, new SupervisorClients());
  }

  KubernetesClusterReconciler(KubernetesClient client, ProviderRegistry providers, Apply apply) {
    this(client, providers, apply, "np.ssp.internal", new SupervisorClients());
  }

  KubernetesClusterReconciler(
      KubernetesClient client,
      ProviderRegistry providers,
      Apply apply,
      String trustDomain,
      SupervisorClients supervisors) {
    this.client = client;
    this.providers = providers;
    this.apply = apply;
    this.trustDomain = trustDomain;
    this.supervisors = supervisors;
  }

  /**
   * Reconcile again when the Cluster API cluster or the ManagedCluster changes (found by their
   * ssp.io/cluster label), or when an add-on in the cluster's namespace changes.
   */
  @Override
  public List<EventSource<?, KubernetesCluster>> prepareEventSources(
      EventSourceContext<KubernetesCluster> context) {
    var capi =
        InformerEventSourceConfiguration.from(CAPI_CLUSTER, KubernetesCluster.class)
            .withName(CAPI_EVENTS)
            .withLabelSelector(Constants.LABEL_MANAGED + "=true")
            .withSecondaryToPrimaryMapper(KubernetesClusterReconciler::byClusterLabel)
            .build();
    var managedClusters =
        InformerEventSourceConfiguration.from(MANAGED_CLUSTER, KubernetesCluster.class)
            .withName("managed-clusters")
            .withLabelSelector(Constants.LABEL_MANAGED + "=true")
            .withSecondaryToPrimaryMapper(KubernetesClusterReconciler::byClusterLabel)
            .build();
    var addOns =
        InformerEventSourceConfiguration.from(MANAGED_CLUSTER_ADDON, KubernetesCluster.class)
            .withName("managed-cluster-addons")
            .withSecondaryToPrimaryMapper((GenericKubernetesResource r) ->
                Set.of(new ResourceID(r.getMetadata().getNamespace())))
            .build();
    return List.of(
        new InformerEventSource<>(capi, context),
        new InformerEventSource<>(managedClusters, context),
        new InformerEventSource<>(addOns, context));
  }

  private static Set<ResourceID> byClusterLabel(GenericKubernetesResource r) {
    String name =
        r.getMetadata().getLabels() == null
            ? null
            : r.getMetadata().getLabels().get(Constants.LABEL_CLUSTER);
    return name == null ? Set.of() : Set.of(new ResourceID(name));
  }

  @Override
  public UpdateControl<KubernetesCluster> reconcile(
      KubernetesCluster cluster, Context<KubernetesCluster> context) {
    String name = cluster.getMetadata().getName();
    String namespace = ClusterNames.namespace(cluster);
    ObjectRef capiRef = new ObjectRef(name, namespace);

    ClusterType type =
        client.resources(ClusterType.class).withName(cluster.getSpec().getType()).get();
    List<String> problems = ClusterRequestRules.validate(cluster, type, null);
    if (type != null) {
      // The admission webhook already checked a changed version; here we only report a request the
      // type no longer allows, without blocking clusters on versions the type has since retired.
      problems = problems.stream().filter(p -> !p.contains("does not allow version")).toList();
    }
    if (!problems.isEmpty()) {
      StatusCalculator.failed(cluster, "InvalidRequest", String.join("; ", problems));
      return UpdateControl.patchStatus(cluster).rescheduleAfter(Duration.ofMinutes(1));
    }

    ClusterProvider provider = providers.get(type.getSpec().getProvider());
    List<HasMetadata> rendered;
    KubernetesClient target = client;
    String targetNamespace = namespace;
    try {
      rendered = provider.render(cluster, type, namespace, sources(provider, type));
      if (provider.remote()) {
        target = supervisors.get(client, type.getSpec().getSupervisor().kubeconfigSecret);
        targetNamespace = provider.targetNamespace(cluster, type, namespace);
      }
    } catch (UnsupportedProviderException | IllegalArgumentException e) {
      StatusCalculator.failed(cluster, "CannotRender", e.getMessage());
      return UpdateControl.patchStatus(cluster).rescheduleAfter(Duration.ofMinutes(5));
    }

    ensureNamespace(cluster, namespace);
    for (HasMetadata object : rendered) {
      apply.apply(target, object);
    }
    register(cluster, namespace);

    Optional<GenericKubernetesResource> capi =
        provider.remote()
            ? Optional.ofNullable(
                target
                    .genericKubernetesResources(CAPI_CLUSTER_CONTEXT)
                    .inNamespace(targetNamespace)
                    .withName(name)
                    .get())
            : currentCapiCluster(context, namespace, name);
    if (provider.remote() && capi.isPresent()) {
      copyKubeconfig(cluster, target, targetNamespace, namespace);
    }
    if (capi.isEmpty()) {
      StatusCalculator.pending(cluster, capiRef, "Cluster API cluster created; waiting for status");
      return UpdateControl.patchStatus(cluster).rescheduleAfter(Duration.ofSeconds(10));
    }
    GenericKubernetesResource managedCluster =
        client.genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT).withName(name).get();
    List<GenericKubernetesResource> addOns =
        client
            .genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_ADDON_CONTEXT)
            .inNamespace(namespace)
            .list()
            .getItems();
    StatusCalculator.compute(
        cluster,
        capiRef,
        CapiClusterStatus.from(
            capi.get(),
            provider.remote()
                ? machines(target, targetNamespace, name)
                : machines(namespace, name)),
        RegistrationStatus.from(managedCluster, addOns),
        type.getSpec().getAddOns());
    LOG.debugf("cluster %s is %s", name, cluster.getStatus().getPhase());

    Duration next =
        cluster.getStatus().getPhase() == Phase.Ready
                && Optional.ofNullable(cluster.getStatus().getKubernetesVersion())
                    .map(v -> v.equals(cluster.getSpec().getVersion()))
                    .orElse(false)
            ? RECHECK_WHEN_STABLE
            : RECHECK_WHILE_CHANGING;
    return UpdateControl.patchStatus(cluster).rescheduleAfter(next);
  }

  /**
   * Deletes in order, refusing while applications are placed on the cluster:
   *
   * <ol>
   *   <li>the {@code ManagedCluster}, while the cluster still runs: OCM's hub only finishes when
   *       the cluster's work agent has removed its {@code ManifestWork}s;
   *   <li>the Cluster API cluster, which removes the machines;
   *   <li>anything left in OCM: a {@code ManagedCluster} the agent registered again in between, and
   *       {@code ManifestWork}s that can never be acknowledged because the cluster is gone;
   *   <li>the namespace.
   * </ol>
   *
   * <p>If the cluster cannot leave OCM cleanly (for example its agent is broken), SSP waits {@link
   * #DEREGISTER_TIMEOUT} and then deletes the machines anyway.
   */
  @Override
  public DeleteControl cleanup(KubernetesCluster cluster, Context<KubernetesCluster> context) {
    String name = cluster.getMetadata().getName();
    String namespace = ClusterNames.namespace(cluster);

    List<String> placed = ApplicationPlacements.on(client, name);
    if (!placed.isEmpty()) {
      markDeleting(
          cluster,
          "Waiting: applications are still placed on this cluster: " + String.join(", ", placed));
      return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofMinutes(1));
    }

    // VKS clusters live on the Supervisor; everything else on the hub.
    KubernetesClient target = client;
    String targetNamespace = namespace;
    ClusterType type =
        client.resources(ClusterType.class).withName(cluster.getSpec().getType()).get();
    if (type != null && providers.get(type.getSpec().getProvider()).remote()) {
      try {
        target = supervisors.get(client, type.getSpec().getSupervisor().kubeconfigSecret);
        targetNamespace =
            providers.get(type.getSpec().getProvider()).targetNamespace(cluster, type, namespace);
      } catch (IllegalArgumentException e) {
        markDeleting(cluster, "Cannot reach the Supervisor: " + e.getMessage());
        return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofMinutes(1));
      }
    }
    var capi =
        target
            .genericKubernetesResources(CAPI_CLUSTER_CONTEXT)
            .inNamespace(targetNamespace)
            .withName(name);
    var mc = client.genericKubernetesResources(OcmObjects.MANAGED_CLUSTER_CONTEXT).withName(name);
    GenericKubernetesResource existingCapi = capi.get();
    GenericKubernetesResource managed = mc.get();

    // 1. Leave OCM while the agent can still clean up.
    if (existingCapi != null && managed != null) {
      if (managed.getMetadata().getDeletionTimestamp() == null) {
        LOG.infof("deleting ManagedCluster %s", name);
        mc.delete();
      }
      if (!deregistrationTimedOut(managed)) {
        markDeleting(cluster, "Removing the cluster from OCM");
        return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofSeconds(5));
      }
    }

    // 2. Delete the machines.
    if (existingCapi != null) {
      if (existingCapi.getMetadata().getDeletionTimestamp() == null) {
        if (managed != null) {
          // Logged once: from here on the Cluster API cluster is already being deleted.
          LOG.warnf(
              "ManagedCluster %s did not leave OCM in %s; deleting the machines",
              name, DEREGISTER_TIMEOUT);
        }
        LOG.infof("deleting Cluster API cluster %s/%s", namespace, name);
        capi.delete();
      }
      markDeleting(cluster, "Deleting the Cluster API cluster and its machines");
      return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofSeconds(10));
    }

    // 3. The cluster is gone: remove what is left in OCM.
    if (managed != null) {
      if (managed.getMetadata().getDeletionTimestamp() == null) {
        LOG.infof("deleting ManagedCluster %s, left after the machines were deleted", name);
        mc.delete();
      }
      releaseOrphanedWork(namespace);
      markDeleting(cluster, "Removing what is left of the cluster in OCM");
      return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofSeconds(5));
    }

    deleteIdentity(name);

    // 4. The namespace.
    var ns = client.namespaces().withName(namespace);
    Namespace current = ns.get();
    if (current != null && isOurs(current.getMetadata().getLabels(), name)) {
      if (current.getMetadata().getDeletionTimestamp() == null) {
        LOG.infof("deleting namespace %s", namespace);
        ns.delete();
      }
      releaseOrphanedWork(namespace);
      markDeleting(cluster, "Deleting namespace " + namespace);
      return DeleteControl.noFinalizerRemoval().rescheduleAfter(Duration.ofSeconds(5));
    }
    return DeleteControl.defaultDelete();
  }

  /** How long a cluster may take to leave OCM before SSP deletes its machines anyway. */
  static final Duration DEREGISTER_TIMEOUT = Duration.ofMinutes(5);

  private static boolean deregistrationTimedOut(GenericKubernetesResource managed) {
    String since = managed.getMetadata().getDeletionTimestamp();
    return since != null
        && java.time.Instant.parse(since)
            .plus(DEREGISTER_TIMEOUT)
            .isBefore(java.time.Instant.now());
  }

  /**
   * Once the cluster's machines are gone, no work agent can acknowledge its {@code ManifestWork}s,
   * and OCM keeps them (and the cluster's namespace) forever. Their cleanup finalizer only waits
   * for that agent, so it is safe to remove.
   */
  private void releaseOrphanedWork(String namespace) {
    var works =
        client.genericKubernetesResources(OcmObjects.MANIFEST_WORK_CONTEXT).inNamespace(namespace);
    for (GenericKubernetesResource work : works.list().getItems()) {
      String workName = work.getMetadata().getName();
      if (work.getMetadata().getDeletionTimestamp() == null) {
        works.withName(workName).delete();
      }
      List<String> finalizers = work.getMetadata().getFinalizers();
      if (finalizers != null && finalizers.contains(OcmObjects.MANIFEST_WORK_FINALIZER)) {
        LOG.infof("releasing ManifestWork %s/%s: its cluster is gone", namespace, workName);
        try {
          works
              .withName(workName)
              .edit(w -> {
                w.getMetadata().getFinalizers().remove(OcmObjects.MANIFEST_WORK_FINALIZER);
                return w;
              });
        } catch (io.fabric8.kubernetes.client.KubernetesClientException e) {
          if (e.getCode() != 404) {
            throw e;
          }
        }
      }
    }
  }

  /**
   * Registers the cluster with OCM: its cluster set, read access for OCM's importer to the
   * cluster's kubeconfig Secret, and the {@code ManagedCluster}. OCM imports the cluster once
   * Cluster API reports it provisioned.
   */
  private void register(KubernetesCluster cluster, String namespace) {
    apply.apply(client, OcmObjects.managedClusterSet(OcmObjects.clusterSet(cluster)));
    for (HasMetadata access : OcmObjects.importerAccess(cluster, namespace)) {
      apply.apply(client, access);
    }
    apply.apply(client, OcmObjects.managedCluster(cluster));
    applyIdentity(cluster);
  }

  /**
   * The hub's SPIRE entry for the cluster's SPIRE server. A hub without SPIRE (no
   * ClusterStaticEntry CRD) registers clusters without it.
   */
  private void applyIdentity(KubernetesCluster cluster) {
    try {
      apply.apply(client, IdentityObjects.spireServerEntry(cluster, trustDomain));
    } catch (KubernetesClientException e) {
      if (e.getCode() != 404) {
        throw e;
      }
      if (!spireMissingLogged) {
        LOG.warn("SPIRE's ClusterStaticEntry API is not on this hub; clusters get no identity");
        spireMissingLogged = true;
      }
    }
  }

  private void deleteIdentity(String name) {
    try {
      client
          .genericKubernetesResources(IdentityObjects.CLUSTER_STATIC_ENTRY_CONTEXT)
          .withName(IdentityObjects.entryName(name))
          .delete();
    } catch (KubernetesClientException e) {
      if (e.getCode() != 404) {
        throw e;
      }
    }
  }

  private void markDeleting(KubernetesCluster cluster, String message) {
    if (cluster.getStatus().getPhase() == Phase.Deleting
        && message.equals(cluster.getStatus().getMessage())) {
      return;
    }
    cluster.getStatus().setPhase(Phase.Deleting);
    cluster.getStatus().setMessage(message);
    try {
      client.resource(cluster).patchStatus();
    } catch (RuntimeException e) {
      LOG.debugf(
          e, "could not update status of %s while deleting", cluster.getMetadata().getName());
    }
  }

  private List<HasMetadata> sources(ClusterProvider provider, ClusterType type) {
    List<HasMetadata> out = new ArrayList<>();
    String ns = type.getSpec().getClusterClass().getNamespace();
    for (String name : provider.sourceConfigMaps(type)) {
      ConfigMap cm = client.configMaps().inNamespace(ns).withName(name).get();
      if (cm == null) {
        throw new IllegalArgumentException(
            "ConfigMap "
                + ns
                + "/"
                + name
                + " listed in clusterResources of type "
                + type.getMetadata().getName()
                + " does not exist");
      }
      out.add(cm);
    }
    return out;
  }

  private void ensureNamespace(KubernetesCluster cluster, String namespace) {
    Namespace ns =
        new NamespaceBuilder()
            .withNewMetadata()
            .withName(namespace)
            .withLabels(CapiObjects.labels(cluster))
            .endMetadata()
            .build();
    apply.apply(client, ns);
  }

  private Optional<GenericKubernetesResource> currentCapiCluster(
      Context<KubernetesCluster> context, String namespace, String name) {
    Optional<GenericKubernetesResource> cached =
        context.getSecondaryResource(GenericKubernetesResource.class, CAPI_EVENTS);
    if (cached.isPresent()) {
      return cached;
    }
    return Optional.ofNullable(
        client
            .genericKubernetesResources(CAPI_CLUSTER_CONTEXT)
            .inNamespace(namespace)
            .withName(name)
            .get());
  }

  /**
   * VKS: the guest cluster's kubeconfig, which Cluster API writes on the Supervisor, copied to the
   * cluster's hub namespace under the name OCM's importer reads ({@code <cluster>-kubeconfig}).
   */
  private void copyKubeconfig(
      KubernetesCluster cluster,
      KubernetesClient supervisor,
      String remoteNamespace,
      String hubNamespace) {
    String name = cluster.getMetadata().getName() + "-kubeconfig";
    io.fabric8.kubernetes.api.model.Secret remote =
        supervisor.secrets().inNamespace(remoteNamespace).withName(name).get();
    if (remote == null) {
      return;
    }
    apply.apply(
        client,
        new io.fabric8.kubernetes.api.model.SecretBuilder()
            .withNewMetadata()
            .withName(name)
            .withNamespace(hubNamespace)
            .withLabels(CapiObjects.labels(cluster))
            .endMetadata()
            .withType(remote.getType())
            .withData(remote.getData())
            .build());
  }

  private List<GenericKubernetesResource> machines(
      KubernetesClient target, String namespace, String cluster) {
    return target
        .genericKubernetesResources(CapiObjects.MACHINE_CONTEXT)
        .inNamespace(namespace)
        .withLabel("cluster.x-k8s.io/cluster-name", cluster)
        .list()
        .getItems();
  }

  private List<GenericKubernetesResource> machines(String namespace, String cluster) {
    return client
        .genericKubernetesResources(CapiObjects.MACHINE_CONTEXT)
        .inNamespace(namespace)
        .withLabel("cluster.x-k8s.io/cluster-name", cluster)
        .list()
        .getItems();
  }

  private static boolean isOurs(java.util.Map<String, String> labels, String clusterName) {
    return labels != null && clusterName.equals(labels.get(Constants.LABEL_CLUSTER));
  }
}
