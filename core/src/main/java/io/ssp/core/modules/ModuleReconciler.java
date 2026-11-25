package io.ssp.core.modules;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.javaoperatorsdk.operator.api.reconciler.Cleaner;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.DeleteControl;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.quarkiverse.operatorsdk.annotations.RBACRule;
import io.ssp.api.modules.Module;
import io.ssp.api.modules.ModuleDefinition;
import io.ssp.api.modules.ModuleDefinitionSpec;
import io.ssp.api.modules.ModuleStatus;
import io.ssp.api.modules.ModuleTrust;
import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.sdk.Events;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * The module manager (ADR-012): turns {@link Module} objects, which Flux applies from {@code
 * modules/*.yaml} in the platform repository, into everything the module brings on every plane, and
 * removes it again when the module is disabled or deleted and nothing uses it.
 */
@ControllerConfiguration(name = "module")
@RBACRule(apiGroups = Constants.GROUP, resources = "*", verbs = "*")
@RBACRule(
    apiGroups = "",
    resources = {"namespaces", "configmaps", "secrets", "events"},
    verbs = "*")
@RBACRule(
    apiGroups = {"source.toolkit.fluxcd.io", "helm.toolkit.fluxcd.io"},
    resources = "*",
    verbs = "*")
@RBACRule(
    apiGroups = {"addon.open-cluster-management.io", "cluster.open-cluster-management.io"},
    resources = "*",
    verbs = "*")
@RBACRule(
    apiGroups = "apiextensions.k8s.io",
    resources = "customresourcedefinitions",
    verbs = {"get", "list", "delete"})
@RBACRule(
    apiGroups = "rbac.authorization.k8s.io",
    resources = {"clusterroles", "roles"},
    verbs = {"get", "list"})
public class ModuleReconciler implements Reconciler<Module>, Cleaner<Module> {
  private static final Logger LOG = Logger.getLogger(ModuleReconciler.class);
  static final Duration RECHECK = Duration.ofSeconds(20);
  static final Duration STABLE = Duration.ofMinutes(10);
  static final String APPROVE = Constants.LABEL_PREFIX + "approve-upgrade";
  public static final String VERIFIED_ON_NP = Constants.LABEL_PREFIX + "verified-on-np";
  static final Duration VERIFY_AFTER = Duration.ofHours(24);

  static final String RESOLVED = "Resolved";
  static final String CONTROL = "ControlPlaneReady";
  static final String ADDONS = "AddOnsReady";
  static final String KINDS = "PlatformKindsApplied";
  static final String EXPERIENCE = "ExperienceRegistered";
  static final String IN_USE = "InUse";

  private final KubernetesClient client;
  private final OciClient oci;
  private final Signatures signatures;
  private final Installer installer;
  private final InUse inUse;
  private final String coreVersion;
  private final String stack;

  public ModuleReconciler(
      KubernetesClient client,
      @ConfigProperty(name = "quarkus.application.version", defaultValue = "1.0.0")
          String coreVersion,
      @ConfigProperty(name = "ssp.stack", defaultValue = "np") String stack) {
    this.client = client;
    this.oci = new OciClient();
    this.signatures = new Signatures(client, oci);
    this.installer = new Installer(client, stack);
    this.inUse = new InUse(client);
    this.coreVersion = coreVersion.replace("-SNAPSHOT", "");
    this.stack = stack;
  }

  @Override
  public UpdateControl<Module> reconcile(Module m, Context<Module> context) {
    ModuleStatus status = m.getStatus() == null ? new ModuleStatus() : m.getStatus();
    m.setStatus(status);
    status.observedGeneration = m.getMetadata().getGeneration();
    String name = m.getMetadata().getName();
    if ("core".equals(name)) {
      return reportCore(m);
    }
    if (!m.getSpec().enabled) {
      return disable(m);
    }

    // 1. Resolve: pull, verify, check dependencies and settings.
    Artifact a;
    ModuleDefinition def;
    try {
      OciClient.Ref ref = OciClient.Ref.parse(m.getSpec().source.oci, m.getSpec().source.version);
      String digest = oci.digest(ref);
      signatures.verify(m.getSpec().source.oci, ref, digest);
      a = oci.pull(new OciClient.Ref(ref.host(), ref.repository(), digest));
      def = Installer.parseDefinition(a);
      if (!m.getSpec().source.version.equals(def.getSpec().version)) {
        return failed(
            m,
            RESOLVED,
            "VersionMismatch",
            "the artifact's module.yaml is version " + def.getSpec().version);
      }
      List<String> problems = resolve(m, def, a);
      if (!problems.isEmpty()) {
        return failed(m, RESOLVED, "Unresolved", String.join("; ", problems));
      }
    } catch (java.io.IOException | IllegalArgumentException e) {
      return failed(m, RESOLVED, "PullFailed", e.getMessage());
    }
    // Upgrades with strategy Manual wait for an approval of exactly this version.
    boolean upgrading =
        status.observedVersion != null && !status.observedVersion.equals(def.getSpec().version);
    if (upgrading
        && "Manual".equals(m.getSpec().upgrade.strategy)
        && !def.getSpec().version.equals(annotation(m, APPROVE))) {
      set(
          m,
          RESOLVED,
          Conditions.FALSE,
          "WaitingForApproval",
          "upgrade to "
              + def.getSpec().version
              + " waits for annotation "
              + APPROVE
              + ": "
              + def.getSpec().version);
      status.phase = ModuleStatus.PENDING;
      return UpdateControl.patchStatus(m).rescheduleAfter(STABLE);
    }
    if (upgrading) {
      ModuleDefinition running = client.resources(ModuleDefinition.class).withName(name).get();
      String problem =
          Resolution.rollbackProblem(
              status.observedVersion,
              def.getSpec().version,
              running == null ? null : running.getSpec());
      if (problem != null) {
        return failed(m, RESOLVED, "RollbackRefused", problem);
      }
    }
    status.digest = a.digest();
    set(m, RESOLVED, Conditions.TRUE, "Resolved", a.reference() + "@" + a.digest());

    // 2-8. Install every plane.
    try {
      status.phase = ModuleStatus.INSTALLING;
      installer.definition(m, a);
      String release = installer.controlPlane(m, def, a, enabledVersions(name));
      installer.extensions(m, def, a);
      status.planes.addOns = installer.addOns(m, def, a);
      // Platform objects need the kinds' CRDs, which the module's chart (or a module it depends
      // on) installs through Flux: apply them once the control plane is up, and wait for a CRD
      // that is not there yet instead of failing.
      ModuleStatus.Control early = installer.controlStatus(name, release);
      String waiting = null;
      if (!early.ready) {
        waiting = "waiting for the control plane";
      } else {
        try {
          status.planes.platformKinds = installer.platformKinds(m, def, a);
        } catch (Installer.MissingKind e) {
          waiting = e.getMessage();
        }
      }
      set(
          m,
          KINDS,
          waiting == null ? Conditions.TRUE : Conditions.FALSE,
          waiting == null ? "Applied" : "Waiting",
          waiting == null ? status.planes.platformKinds.size() + " platform kinds" : waiting);
      installer.observability(m, def, a, enabledVersions(name).containsKey("observability"));
      status.planes.experience = installer.experience(m, def, a);
      set(
          m,
          EXPERIENCE,
          Conditions.TRUE,
          "Registered",
          status.planes.experience.views + " views, " + status.planes.experience.forms + " forms");
      status.planes.control = installer.controlStatus(name, release);
      if (def.getSpec().planes.control.api != null) {
        status.api =
            "http://"
                + def.getSpec().planes.control.api.service
                + "."
                + Installer.namespace(name)
                + ".svc:"
                + def.getSpec().planes.control.api.port
                + (def.getSpec().planes.control.api.basePath == null
                    ? ""
                    : def.getSpec().planes.control.api.basePath);
      }
      status.permissions = permissions(name);
    } catch (RuntimeException e) {
      LOG.warnf(e, "module %s: install failed", name);
      return failed(m, CONTROL, "InstallFailed", e.getMessage());
    }
    set(
        m,
        CONTROL,
        status.planes.control.ready ? Conditions.TRUE : Conditions.FALSE,
        status.planes.control.ready ? "Ready" : "Installing",
        status.planes.control.message);
    boolean addOnsReady = status.planes.addOns.stream().allMatch(x -> x.available == x.clusters);
    set(
        m,
        ADDONS,
        addOnsReady ? Conditions.TRUE : Conditions.FALSE,
        addOnsReady ? "Available" : "Rolling",
        status.planes.addOns.stream()
            .map(x -> x.name + " " + x.available + "/" + x.clusters)
            .reduce((x, y) -> x + ", " + y)
            .orElse("none"));
    boolean kindsApplied = Conditions.TRUE.equals(conditionStatus(m, KINDS));
    boolean ready = status.planes.control.ready && addOnsReady && kindsApplied;
    if (ready && !def.getSpec().version.equals(status.observedVersion)) {
      Events.normal(client, m, "Installed", name + " " + def.getSpec().version + " is ready");
    }
    status.phase = ready ? ModuleStatus.READY : ModuleStatus.INSTALLING;
    if (ready) {
      status.observedVersion = def.getSpec().version;
      attestOnNp(m);
    }
    set(
        m,
        Conditions.READY,
        ready ? Conditions.TRUE : Conditions.FALSE,
        ready ? "Ready" : "Installing",
        ready
            ? name + " " + def.getSpec().version + " is ready"
            : "installing " + def.getSpec().version);
    status.inUse = List.of();
    return UpdateControl.patchStatus(m).rescheduleAfter(ready ? STABLE : RECHECK);
  }

  /** Disabling: refuse while in use, then remove (or orphan) everything. */
  private UpdateControl<Module> disable(Module m) {
    String name = m.getMetadata().getName();
    ModuleStatus status = m.getStatus();
    ModuleDefinition def = client.resources(ModuleDefinition.class).withName(name).get();
    if (def == null && status.phase == null) {
      status.phase = ModuleStatus.PENDING;
      set(m, Conditions.READY, Conditions.FALSE, "Disabled", "not installed");
      return UpdateControl.patchStatus(m);
    }
    if (!m.getSpec().orphan && def != null) {
      List<ModuleStatus.InUse> uses = usage(name, def.getSpec());
      status.inUse = uses;
      if (!uses.isEmpty()) {
        status.phase = ModuleStatus.REMOVING;
        set(
            m,
            IN_USE,
            Conditions.TRUE,
            "InUse",
            uses.stream()
                .map(u -> u.count + " " + u.what)
                .reduce((x, y) -> x + "; " + y)
                .orElse(""));
        set(
            m,
            Conditions.READY,
            Conditions.FALSE,
            "InUse",
            "removal waits until nothing uses " + name);
        return UpdateControl.patchStatus(m).rescheduleAfter(RECHECK);
      }
    }
    status.phase = ModuleStatus.REMOVING;
    if (m.getSpec().orphan) {
      orphan(name);
    } else {
      Artifact a = pullQuietly(m);
      installer.remove(m, def, a);
      if (!installer.releaseGone(name)) {
        set(
            m,
            Conditions.READY,
            Conditions.FALSE,
            "Removing",
            "waiting for Helm to uninstall " + name);
        return UpdateControl.patchStatus(m).rescheduleAfter(RECHECK);
      }
      installer.deleteNamespace(name);
    }
    client.resources(ModuleDefinition.class).withName(name).delete();
    status.phase = ModuleStatus.PENDING;
    status.observedVersion = null;
    status.inUse = List.of();
    set(m, IN_USE, Conditions.FALSE, "Unused", "");
    set(m, Conditions.READY, Conditions.FALSE, "Disabled", name + " is removed");
    Events.normal(client, m, "Removed", name + " is removed");
    return UpdateControl.patchStatus(m).rescheduleAfter(STABLE);
  }

  @Override
  public DeleteControl cleanup(Module m, Context<Module> context) {
    if ("core".equals(m.getMetadata().getName())) {
      return DeleteControl.defaultDelete();
    }
    m.getSpec().enabled = false;
    if (m.getStatus() == null) {
      m.setStatus(new ModuleStatus());
    }
    UpdateControl<Module> r = disable(m);
    if (ModuleStatus.PENDING.equals(m.getStatus().phase)) {
      return DeleteControl.defaultDelete();
    }
    return DeleteControl.noFinalizerRemoval()
        .rescheduleAfter(r.getScheduleDelay().orElse(RECHECK.toMillis()));
  }

  /** Cut-over way back: drop the module's ownership but leave every object it brought in place. */
  private void orphan(String name) {
    client
        .genericKubernetesResources("helm.toolkit.fluxcd.io/v2", "HelmRelease")
        .inNamespace(Installer.namespace(name))
        .withName(name)
        .edit(hr -> {
          @SuppressWarnings("unchecked")
          Map<String, Object> spec = (Map<String, Object>) hr.getAdditionalProperties().get("spec");
          spec.put("suspend", true);
          return hr;
        });
  }

  private List<String> resolve(Module m, ModuleDefinition def, Artifact a) {
    Map<String, String> versions = enabledVersions(m.getMetadata().getName());
    var schema =
        def.getSpec().config.schema == null
            ? null
            : Installer.readTree(a.text(def.getSpec().config.schema), def.getSpec().config.schema);
    List<String> problems =
        new java.util.ArrayList<>(
            Resolution.problems(
                m.getMetadata().getName(),
                def.getSpec(),
                new Resolution.Hub(coreVersion, stack, versions),
                m.getSpec().config,
                schema));
    for (ModuleTrust t : client.resources(ModuleTrust.class).list().getItems()) {
      if (t.getSpec().requireNpAttestation
          && !m.getSpec().source.version.equals(annotation(m, VERIFIED_ON_NP))) {
        problems.add(
            "version "
                + m.getSpec().source.version
                + " has not been verified on np ("
                + VERIFIED_ON_NP
                + ")");
      }
      if (!def.getSpec().privileged.isEmpty()
          && !t.getSpec().privileged.contains(m.getMetadata().getName())) {
        problems.add(
            "module asks for privileged rules ("
                + def.getSpec().privileged.getFirst().reason
                + "); add it to ModuleTrust.spec.privileged");
      }
    }
    return problems;
  }

  /** Versions of every other enabled module (resolved ones), and core's. */
  private Map<String, String> enabledVersions(String except) {
    Map<String, String> out = new LinkedHashMap<>();
    for (Module other : client.resources(Module.class).list().getItems()) {
      String n = other.getMetadata().getName();
      if (!n.equals(except)
          && other.getSpec() != null
          && other.getSpec().enabled
          && !"core".equals(n)) {
        out.put(n, other.getSpec().source.version);
      }
    }
    return out;
  }

  private List<ModuleStatus.InUse> usage(String name, ModuleDefinitionSpec def) {
    Set<String> traits = new HashSet<>();
    Set<String> types = new HashSet<>();
    for (HasMetadata o :
        client
            .resources(io.ssp.api.v1alpha1.ClusterTrait.class)
            .withLabel(Constants.LABEL_MODULE, name)
            .list()
            .getItems()) {
      traits.add(o.getMetadata().getName());
    }
    for (HasMetadata o :
        client
            .resources(io.ssp.api.v1alpha1.ClusterComponentType.class)
            .withLabel(Constants.LABEL_MODULE, name)
            .list()
            .getItems()) {
      types.add(o.getMetadata().getName());
    }
    Map<String, ModuleDefinitionSpec> enabled = new LinkedHashMap<>();
    for (ModuleDefinition d : client.resources(ModuleDefinition.class).list().getItems()) {
      enabled.put(d.getMetadata().getName(), d.getSpec());
    }
    return inUse.check(name, def, traits, types, Resolution.dependents(name, enabled));
  }

  /** The rules the module's ClusterRoles grant, for status and review. */
  private List<String> permissions(String name) {
    List<String> out = new java.util.ArrayList<>();
    for (var role :
        client.rbac().clusterRoles().withLabel(Constants.LABEL_MODULE, name).list().getItems()) {
      for (var rule : role.getRules()) {
        out.add(
            String.join(",", rule.getVerbs())
                + " "
                + String.join(",", rule.getResources())
                + " ("
                + String.join(",", rule.getApiGroups())
                + ")");
      }
    }
    return out;
  }

  /** On np: a version Ready for 24 hours is attested, so pr may run it (07 Security). */
  private void attestOnNp(Module m) {
    if (!"np".equals(stack)) {
      return;
    }
    String version = m.getSpec().source.version;
    var ready = Conditions.find(m.getStatus().conditions, Conditions.READY);
    if (ready.isEmpty() || !Conditions.TRUE.equals(ready.get().getStatus())) {
      return;
    }
    Instant since = Instant.parse(ready.get().getLastTransitionTime());
    if (Instant.now().isAfter(since.plus(VERIFY_AFTER))
        && !version.equals(annotation(m, VERIFIED_ON_NP))) {
      client
          .resources(Module.class)
          .withName(m.getMetadata().getName())
          .edit(x -> {
            Map<String, String> ann =
                new LinkedHashMap<>(
                    x.getMetadata().getAnnotations() == null
                        ? Map.of()
                        : x.getMetadata().getAnnotations());
            ann.put(VERIFIED_ON_NP, version);
            x.getMetadata().setAnnotations(ann);
            return x;
          });
    }
  }

  private UpdateControl<Module> reportCore(Module m) {
    m.getStatus().phase = ModuleStatus.READY;
    m.getStatus().observedVersion = coreVersion;
    set(
        m,
        Conditions.READY,
        Conditions.TRUE,
        "Ready",
        "core " + coreVersion + " on stack " + stack);
    return UpdateControl.patchStatus(m).rescheduleAfter(STABLE);
  }

  private Artifact pullQuietly(Module m) {
    try {
      OciClient.Ref ref =
          OciClient.Ref.parse(
              m.getSpec().source.oci,
              m.getStatus().digest != null ? m.getStatus().digest : m.getSpec().source.version);
      return oci.pull(ref);
    } catch (java.io.IOException | RuntimeException e) {
      LOG.warnf(
          "module %s: cannot pull its artifact for removal (%s); removing what is labelled",
          m.getMetadata().getName(), e.getMessage());
      return null;
    }
  }

  private UpdateControl<Module> failed(Module m, String type, String reason, String message) {
    set(m, type, Conditions.FALSE, reason, message);
    set(m, Conditions.READY, Conditions.FALSE, reason, message);
    m.getStatus().phase = ModuleStatus.FAILED;
    return UpdateControl.patchStatus(m).rescheduleAfter(Duration.ofMinutes(1));
  }

  private static String annotation(Module m, String key) {
    Map<String, String> a = m.getMetadata().getAnnotations();
    return a == null ? null : a.get(key);
  }

  private static String conditionStatus(Module m, String type) {
    return m.getStatus().conditions.stream()
        .filter(c -> type.equals(c.getType()))
        .map(c -> c.getStatus())
        .findFirst()
        .orElse(null);
  }

  private static void set(Module m, String type, String status, String reason, String message) {
    Conditions.set(
        m.getStatus().conditions,
        type,
        status,
        reason,
        message == null ? "" : message,
        m.getMetadata().getGeneration());
  }
}
