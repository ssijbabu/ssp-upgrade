package io.ssp.core.modules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.OwnerReference;
import io.fabric8.kubernetes.api.model.OwnerReferenceBuilder;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.ExtensionSchema;
import io.ssp.api.modules.ExtensionSchemaSpec;
import io.ssp.api.modules.Module;
import io.ssp.api.modules.ModuleDefinition;
import io.ssp.api.modules.ModuleDefinitionSpec;
import io.ssp.api.modules.ModuleSpec;
import io.ssp.api.modules.ModuleStatus;
import io.ssp.api.modules.NoticeSource;
import io.ssp.api.modules.NoticeSourceSpec;
import io.ssp.api.modules.RenderHook;
import io.ssp.api.modules.RenderHookSpec;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.sdk.Apply;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The install steps of the module manager (ADR-012), each idempotent and owned by the {@link
 * Module}: definition, control plane (Flux), extensions, add-ons, platform kinds, observability,
 * experience. {@link #remove} undoes them in reverse order.
 */
public class Installer {
  public static final String FIELD_MANAGER = "ssp-module-manager";
  public static final String SYSTEM_NAMESPACE = "ssp-system";
  public static final String ADDONS_NAMESPACE = "ssp-addons";
  public static final String USER_KEY_SECRET = "ssp-portal-user-signing";
  public static final String LABEL_EXPERIENCE = Constants.LABEL_PREFIX + "experience";
  public static final String LABEL_ALERT_RULES = Constants.LABEL_PREFIX + "alert-rules";

  static final YAMLMapper YAML = new YAMLMapper();

  private final KubernetesClient client;
  private final Apply apply = Apply.serverSide(FIELD_MANAGER);

  /** The hub's stack (np or pr): charts get it as ssp.stack, for objects only one stack has. */
  private final String stack;

  public Installer(KubernetesClient client) {
    this(client, "np");
  }

  public Installer(KubernetesClient client, String stack) {
    this.client = client;
    this.stack = stack;
  }

  public static String namespace(String module) {
    return "ssp-module-" + module;
  }

  // ---- 2. Definition ---------------------------------------------------------------------------

  public ModuleDefinition definition(Module m, Artifact a) {
    ModuleDefinition def = parseDefinition(a);
    def.setMetadata(
        new ObjectMetaBuilder()
            .withName(m.getMetadata().getName())
            .withLabels(Map.of(Constants.LABEL_MODULE, m.getMetadata().getName()))
            .withAnnotations(Map.of(Constants.LABEL_PREFIX + "digest", a.digest()))
            .withOwnerReferences(owner(m))
            .build());
    return apply.apply(client, def);
  }

  public static ModuleDefinition parseDefinition(Artifact a) {
    try {
      ModuleDefinition def = YAML.readValue(a.moduleYaml(), ModuleDefinition.class);
      if (def.getSpec() == null) {
        throw new IllegalArgumentException("module.yaml has no spec");
      }
      return def;
    } catch (java.io.IOException e) {
      throw new IllegalArgumentException("module.yaml: " + e.getMessage(), e);
    }
  }

  // ---- 3. Control plane
  // --------------------------------------------------------------------------

  /** Namespace, secrets, Flux OCIRepository and HelmRelease. Returns the release name. */
  public String controlPlane(
      Module m, ModuleDefinition def, Artifact a, Map<String, String> enabledVersions) {
    String name = m.getMetadata().getName();
    String ns = namespace(name);
    apply.apply(
        client,
        new NamespaceBuilder()
            .withNewMetadata()
            .withName(ns)
            .withLabels(Map.of(Constants.LABEL_MODULE, name, Constants.LABEL_MANAGED, "true"))
            .endMetadata()
            .build());
    copySecret(SYSTEM_NAMESPACE, USER_KEY_SECRET, ns, USER_KEY_SECRET, name);
    for (ModuleDefinitionSpec.SecretRequest req : def.getSpec().config.secretRefs) {
      ModuleSpec.SecretRef ref = m.getSpec().secretRefs.get(req.name);
      if (ref != null) {
        copySecret(ref.namespace, ref.name, ns, req.name, name);
      }
    }
    if (def.getSpec().planes.control.chart == null || a.chart() == null) {
      return null;
    }
    String version = m.getSpec().source.version;
    GenericKubernetesResource repo = new GenericKubernetesResource();
    repo.setApiVersion("source.toolkit.fluxcd.io/v1");
    repo.setKind("OCIRepository");
    repo.setMetadata(meta(name, ns, m));
    repo.setAdditionalProperty(
        "spec",
        Map.of(
            "interval",
            "10m",
            "url",
            m.getSpec().source.oci,
            "ref",
            Map.of("digest", a.digest()),
            "layerSelector",
            Map.of("mediaType", OciClient.CHART_MEDIA, "operation", "copy"),
            "insecure",
            m.getSpec().source.oci.contains("localhost")
                || m.getSpec().source.oci.contains(".svc")));
    apply.apply(client, repo);

    ObjectNode values = Serialization.jsonMapper().createObjectNode();
    if (def.getSpec().config.defaults != null && def.getSpec().config.defaults.isObject()) {
      values.setAll((ObjectNode) def.getSpec().config.defaults);
    }
    if (m.getSpec().config != null && m.getSpec().config.isObject()) {
      values.setAll((ObjectNode) m.getSpec().config);
    }
    ObjectNode ssp = values.putObject("ssp");
    ssp.put("module", name);
    ssp.put("stack", stack);
    // The groups of the module's own CRDs (plural.group): viewers may read them.
    ssp.put(
        "groups",
        String.join(
            ",",
            new java.util.TreeSet<>(
                def.getSpec().planes.control.crds.stream()
                    .filter(c -> c.contains("."))
                    .map(c -> c.substring(c.indexOf('.') + 1))
                    .toList())));
    ssp.put("version", version);
    ssp.put("namespace", ns);
    ssp.put("modules", String.join(",", enabledVersions.keySet()));
    ssp.put("userKeySecret", USER_KEY_SECRET);
    ssp.put("adopt", m.getSpec().adopt);
    if (def.getSpec().planes.control.api != null) {
      ssp.put("apiService", def.getSpec().planes.control.api.service);
      ssp.put("apiPort", def.getSpec().planes.control.api.port);
    }
    GenericKubernetesResource release = new GenericKubernetesResource();
    release.setApiVersion("helm.toolkit.fluxcd.io/v2");
    release.setKind("HelmRelease");
    release.setMetadata(meta(name, ns, m));
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("interval", "10m");
    spec.put("releaseName", "ssp-module-" + name);
    spec.put("chartRef", Map.of("kind", "OCIRepository", "name", name, "namespace", ns));
    spec.put("install", Map.of("crds", "CreateReplace", "remediation", Map.of("retries", 3)));
    spec.put("upgrade", Map.of("crds", "CreateReplace", "remediation", Map.of("retries", 3)));
    spec.put("uninstall", Map.of("keepHistory", false));
    spec.put("values", Serialization.jsonMapper().convertValue(values, Map.class));
    release.setAdditionalProperty("spec", spec);
    apply.apply(client, release);
    return "ssp-module-" + name;
  }

  /** The HelmRelease's Ready condition: (ready, message). */
  @SuppressWarnings("unchecked")
  public ModuleStatus.Control controlStatus(String module, String release) {
    ModuleStatus.Control c = new ModuleStatus.Control();
    c.release = release;
    c.namespace = namespace(module);
    if (release == null) {
      c.ready = true;
      c.message = "no control-plane part";
      return c;
    }
    GenericKubernetesResource hr =
        client
            .genericKubernetesResources("helm.toolkit.fluxcd.io/v2", "HelmRelease")
            .inNamespace(namespace(module))
            .withName(module)
            .get();
    c.ready = false;
    c.message = "waiting for Flux";
    if (hr != null && hr.getAdditionalProperties().get("status") instanceof Map<?, ?> st) {
      for (Object o :
          (List<Object>) ((Map<String, Object>) st).getOrDefault("conditions", List.of())) {
        Map<String, Object> cond = (Map<String, Object>) o;
        if ("Ready".equals(cond.get("type"))) {
          c.ready = "True".equals(cond.get("status"));
          c.message = String.valueOf(cond.get("message"));
        }
      }
    }
    return c;
  }

  // ---- 4. Extensions
  // -------------------------------------------------------------------------------

  public void extensions(Module m, ModuleDefinition def, Artifact a) {
    String name = m.getMetadata().getName();
    ModuleDefinitionSpec.Control control = def.getSpec().planes.control;
    for (ModuleDefinitionSpec.Section s : control.extensions.sections) {
      ExtensionSchema es = new ExtensionSchema();
      es.setMetadata(meta(s.kind.toLowerCase(java.util.Locale.ROOT) + "." + s.name, null, m));
      ExtensionSchemaSpec spec = new ExtensionSchemaSpec();
      spec.module = name;
      spec.kind = s.kind;
      spec.section = s.name;
      ExtensionSchemaSpec.Version v = new ExtensionSchemaSpec.Version();
      v.name = "v1";
      v.openAPIV3Schema = s.schema == null ? null : readTree(a.text(s.schema), s.schema);
      spec.versions.add(v);
      es.setSpec(spec);
      apply.apply(client, es);
    }
    for (ModuleDefinitionSpec.Hook h : control.renderHooks) {
      if (control.api == null) {
        throw new IllegalArgumentException("render hook " + h.name + " needs planes.control.api");
      }
      RenderHook hook = new RenderHook();
      hook.setMetadata(meta(name + "." + h.name, null, m));
      RenderHookSpec spec = new RenderHookSpec();
      spec.module = name;
      spec.phase = h.phase;
      spec.when = h.when;
      spec.kinds = h.kinds;
      spec.timeoutSeconds = h.timeoutSeconds == null ? 5 : h.timeoutSeconds;
      spec.failurePolicy = h.failurePolicy == null ? "Fail" : h.failurePolicy;
      spec.order = h.order == null ? 100 : h.order;
      spec.service = new RenderHookSpec.Service();
      spec.service.namespace = namespace(name);
      spec.service.name = control.api.service;
      spec.service.port = control.api.port;
      spec.service.path = h.path == null ? "/render/v1" : h.path;
      hook.setSpec(spec);
      apply.apply(client, hook);
    }
    if (!control.notices.isEmpty()) {
      NoticeSource ns = new NoticeSource();
      ns.setMetadata(meta(name, null, m));
      NoticeSourceSpec spec = new NoticeSourceSpec();
      spec.module = name;
      for (ModuleDefinitionSpec.Notice n : control.notices) {
        NoticeSourceSpec.Resource r = new NoticeSourceSpec.Resource();
        r.group = n.group;
        r.version = n.version;
        r.resource = n.resource;
        r.fieldSelector = n.fieldSelector;
        spec.resources.add(r);
      }
      ns.setSpec(spec);
      apply.apply(client, ns);
    }
  }

  // ---- 5. Add-ons
  // ------------------------------------------------------------------------------------

  /**
   * The module's add-ons on the data and build planes; a Placement per add-on with cluster types.
   */
  public List<ModuleStatus.AddOn> addOns(Module m, ModuleDefinition def, Artifact a) {
    String name = m.getMetadata().getName();
    List<ModuleStatus.AddOn> out = new ArrayList<>();
    List<ModuleDefinitionSpec.AddOn> all = new ArrayList<>(def.getSpec().planes.data.addOns);
    all.addAll(def.getSpec().planes.build.addOns);
    Map<String, String> stack = null;
    for (ModuleDefinitionSpec.AddOn addOn : all) {
      String text = a.text(addOn.template);
      if (text == null) {
        throw new IllegalArgumentException(
            "add-on " + addOn.name + ": " + addOn.template + " not in the artifact");
      }
      if (STACK_VARIABLE.matcher(text).find()) {
        if (stack == null) {
          stack = stackValues();
        }
        text = substitute(text, stack, addOn.name);
      }
      String placement = null;
      if (!addOn.clusterTypes.isEmpty()) {
        placement = "ssp-module-" + name + "-" + addOn.name;
        apply.apply(client, placement(placement, addOn.clusterTypes, m));
      }
      for (HasMetadata o : load(text)) {
        label(o, name, m);
        if (placement != null && "ClusterManagementAddOn".equals(o.getKind())) {
          usePlacement((GenericKubernetesResource) o, placement);
        }
        apply.apply(client, o);
      }
      out.add(addOnStatus(addOn.name));
    }
    return out;
  }

  /** {@code ${SSP_...}} in add-on templates: the stack's values (hub host, trust domain, roots). */
  static final java.util.regex.Pattern STACK_VARIABLE =
      java.util.regex.Pattern.compile("\\$\\{(SSP_[A-Z0-9_]+)\\}");

  /** Where the stack's values are: written by the platform install (locally hack/identity.sh). */
  static final String STACK_VALUES_NAMESPACE = "flux-system";

  static final String STACK_VALUES = "ssp-trust-roots";

  Map<String, String> stackValues() {
    ConfigMap cm =
        client.configMaps().inNamespace(STACK_VALUES_NAMESPACE).withName(STACK_VALUES).get();
    return cm == null || cm.getData() == null ? Map.of() : cm.getData();
  }

  /**
   * Replaces the stack variables, as Flux's post-build substitution did before add-ons moved into
   * modules. A variable the stack does not define is an error, not an empty string: an add-on with
   * a blank trust domain or root would be installed on every cluster and fail there.
   */
  static String substitute(String text, Map<String, String> values, String addOn) {
    java.util.regex.Matcher m = STACK_VARIABLE.matcher(text);
    StringBuilder out = new StringBuilder();
    java.util.Set<String> missing = new java.util.TreeSet<>();
    while (m.find()) {
      String v = values.get(m.group(1));
      if (v == null) {
        missing.add(m.group(1));
        v = m.group(0);
      }
      m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(v));
    }
    m.appendTail(out);
    if (!missing.isEmpty()) {
      throw new IllegalArgumentException(
          "add-on "
              + addOn
              + " needs "
              + String.join(", ", missing)
              + " from ConfigMap "
              + STACK_VALUES_NAMESPACE
              + "/"
              + STACK_VALUES);
    }
    return out.toString();
  }

  static GenericKubernetesResource placement(String name, List<String> clusterTypes, Module m) {
    GenericKubernetesResource p = new GenericKubernetesResource();
    p.setApiVersion("cluster.open-cluster-management.io/v1beta1");
    p.setKind("Placement");
    p.setMetadata(meta(name, ADDONS_NAMESPACE, m));
    p.setAdditionalProperty(
        "spec",
        Map.of(
            "clusterSets", List.of("global"),
            "predicates",
                List.of(
                    Map.of(
                        "requiredClusterSelector",
                        Map.of(
                            "labelSelector",
                            Map.of(
                                "matchLabels", Map.of(Constants.LABEL_MANAGED, "true"),
                                "matchExpressions",
                                    List.of(
                                        Map.of(
                                            "key",
                                            Constants.LABEL_TYPE,
                                            "operator",
                                            "In",
                                            "values",
                                            clusterTypes))))))));
    return p;
  }

  @SuppressWarnings("unchecked")
  static void usePlacement(GenericKubernetesResource cma, String placement) {
    Map<String, Object> spec =
        (Map<String, Object>)
            cma.getAdditionalProperties().computeIfAbsent("spec", k -> new LinkedHashMap<>());
    spec.put(
        "installStrategy",
        Map.of(
            "type",
            "Placements",
            "placements",
            List.of(Map.of("name", placement, "namespace", ADDONS_NAMESPACE))));
  }

  @SuppressWarnings("unchecked")
  ModuleStatus.AddOn addOnStatus(String addOn) {
    ModuleStatus.AddOn s = new ModuleStatus.AddOn();
    s.name = addOn;
    try {
      for (GenericKubernetesResource mca :
          client
              .genericKubernetesResources(
                  "addon.open-cluster-management.io/v1alpha1", "ManagedClusterAddOn")
              .inAnyNamespace()
              .list()
              .getItems()) {
        if (!addOn.equals(mca.getMetadata().getName())) {
          continue;
        }
        s.clusters++;
        Object st = mca.getAdditionalProperties().get("status");
        if (st instanceof Map<?, ?> map) {
          for (Object o :
              (List<Object>) ((Map<String, Object>) map).getOrDefault("conditions", List.of())) {
            Map<String, Object> c = (Map<String, Object>) o;
            if ("Available".equals(c.get("type")) && "True".equals(c.get("status"))) {
              s.available++;
            }
          }
        }
      }
    } catch (KubernetesClientException e) {
      if (e.getCode() != 404) {
        throw e;
      }
    }
    return s;
  }

  // ---- 6. Platform kinds
  // ----------------------------------------------------------------------------

  /** A platform object whose kind the API server does not know yet (its CRD is still coming). */
  public static class MissingKind extends RuntimeException {
    public MissingKind(String apiVersion, String kind) {
      super("waiting for the CRD of " + kind + " (" + apiVersion + ")");
    }
  }

  /**
   * The module manager applies a module's platform objects as core. Core may write SSP's own
   * groups; anything else (Cluster API templates, for a cluster provider) needs the module's
   * privileged rules, which the hub approved in ModuleTrust.spec.privileged: they are granted to
   * core in a ClusterRole of the module's own, which goes with the Module.
   */
  void platformAccess(Module m, ModuleDefinition def) {
    String name = "ssp-module-" + m.getMetadata().getName() + "-platform";
    if (def.getSpec().privileged.isEmpty()) {
      client.rbac().clusterRoleBindings().withName(name).delete();
      client.rbac().clusterRoles().withName(name).delete();
      return;
    }
    var rules =
        def.getSpec().privileged.stream()
            .map(r ->
                new io.fabric8.kubernetes.api.model.rbac.PolicyRuleBuilder()
                    .withApiGroups(r.apiGroups)
                    .withResources(r.resources)
                    .withVerbs(r.verbs)
                    .build())
            .toList();
    var role =
        new io.fabric8.kubernetes.api.model.rbac.ClusterRoleBuilder()
            .withMetadata(meta(name, null, m))
            .withRules(rules)
            .build();
    var binding =
        new io.fabric8.kubernetes.api.model.rbac.ClusterRoleBindingBuilder()
            .withMetadata(meta(name, null, m))
            .withNewRoleRef("rbac.authorization.k8s.io", "ClusterRole", name)
            .addNewSubject()
            .withKind("ServiceAccount")
            .withName("ssp-core")
            .withNamespace(SYSTEM_NAMESPACE)
            .endSubject()
            .build();
    apply.apply(client, role);
    apply.apply(client, binding);
  }

  public List<String> platformKinds(Module m, ModuleDefinition def, Artifact a) {
    platformAccess(m, def);
    List<String> applied = new ArrayList<>();
    for (String path : a.expand(def.getSpec().platform.kinds)) {
      for (HasMetadata o : load(a.text(path))) {
        if (o.getApiVersion() != null && o.getApiVersion().startsWith("kustomize.config.k8s.io/")) {
          throw new IllegalArgumentException(
              path + " is a kustomization: platform kinds are plain objects (ssp-module verify)");
        }
        try {
          refuseTakeover(o, m);
          label(o, m.getMetadata().getName(), m);
          apply.apply(client, o);
        } catch (KubernetesClientException e) {
          if (isMissingKind(e)) {
            throw new MissingKind(o.getApiVersion(), o.getKind());
          }
          throw e;
        }
        applied.add(o.getKind() + "/" + o.getMetadata().getName());
      }
    }
    return applied;
  }

  /**
   * A platform object that exists already and is not this module's (another module's, or the hub's
   * own, like kind's kindnet role) is not taken over: labelling it would make the Module its owner,
   * and removing the Module would delete it. {@code adopt: true} (cut-over) allows it.
   */
  void refuseTakeover(HasMetadata o, Module m) {
    if (m.getSpec().adopt) {
      return;
    }
    HasMetadata existing = Apply.resource(client, o).get();
    if (existing == null) {
      return;
    }
    refuseTakeover(o, existing, m.getMetadata().getName());
  }

  static void refuseTakeover(HasMetadata o, HasMetadata existing, String module) {
    Map<String, String> labels = existing.getMetadata().getLabels();
    String owner = labels == null ? null : labels.get(Constants.LABEL_MODULE);
    if (!module.equals(owner)) {
      throw new IllegalArgumentException(
          o.getKind()
              + " "
              + (o.getMetadata().getNamespace() == null ? "" : o.getMetadata().getNamespace() + "/")
              + o.getMetadata().getName()
              + " exists and is "
              + (owner == null ? "not a module's" : "module " + owner + "'s")
              + ": not taking it over (set adopt: true on the Module to adopt it)");
    }
  }

  /** Discovery found no such kind, or the API server answered 404 for its resource path. */
  static boolean isMissingKind(KubernetesClientException e) {
    String msg = e.getMessage() == null ? "" : e.getMessage();
    return msg.contains("Could not find the metadata for the given apiVersion and kind")
        || (e.getCode() == 404 && msg.contains("the server could not find the requested resource"));
  }

  // ---- 7. Observability
  // ------------------------------------------------------------------------------

  public void observability(
      Module m, ModuleDefinition def, Artifact a, boolean observabilityEnabled) {
    if (!observabilityEnabled) {
      return;
    }
    String name = m.getMetadata().getName();
    Map<String, String> rules = new LinkedHashMap<>();
    for (String p : a.expand(def.getSpec().planes.observability.alertRules)) {
      rules.put(p.replace('/', '_'), a.text(p));
    }
    if (!rules.isEmpty()) {
      apply.apply(
          client,
          configMap(
              "ssp-module-" + name + "-alert-rules",
              namespace(name),
              rules,
              Map.of(LABEL_ALERT_RULES, "true"),
              m));
    }
    Map<String, String> dashboards = new LinkedHashMap<>();
    for (String p : a.expand(def.getSpec().planes.observability.dashboards)) {
      dashboards.put(p.substring(p.lastIndexOf('/') + 1), a.text(p));
    }
    if (!dashboards.isEmpty()) {
      apply.apply(
          client,
          configMap(
              "ssp-module-" + name + "-dashboards",
              namespace(name),
              dashboards,
              Map.of("grafana_dashboard", "1"),
              m));
    }
  }

  // ---- 8. Experience
  // -------------------------------------------------------------------------------

  /**
   * Views, forms, CLI commands, docs and the coded bundle, in one ConfigMap per module in {@code
   * ssp-system} that the portal backend and the CLI read (ADR-014).
   */
  public ModuleStatus.Experience experience(Module m, ModuleDefinition def, Artifact a) {
    String name = m.getMetadata().getName();
    ModuleDefinitionSpec.Experience x = def.getSpec().planes.experience;
    ModuleStatus.Experience s = new ModuleStatus.Experience();
    Map<String, String> data = new LinkedHashMap<>();
    List<String> views = a.expand(x.views);
    data.put("views.yaml", joinDocuments(a, views));
    List<String> forms = a.expand(x.forms);
    data.put("forms.yaml", joinDocuments(a, forms));
    if (x.cli != null && a.has(x.cli)) {
      data.put("commands.yaml", a.text(x.cli));
      s.commands = 1;
    }
    if (x.docs != null) {
      for (String d : a.glob(Artifact.normalize(x.docs).replaceAll("/$", "") + "/*.md")) {
        data.put("doc." + d.substring(d.lastIndexOf('/') + 1), a.text(d));
      }
    }
    ObjectNode info = Serialization.jsonMapper().createObjectNode();
    info.put("module", name);
    info.put("version", m.getSpec().source.version);
    info.put("displayName", def.getSpec().displayName);
    info.put("description", def.getSpec().description);
    if (def.getSpec().planes.control.api != null) {
      info.put("apiService", def.getSpec().planes.control.api.service);
      info.put("apiPort", def.getSpec().planes.control.api.port);
      info.put("apiBasePath", def.getSpec().planes.control.api.basePath);
      info.put("apiNamespace", namespace(name));
    }
    info.put("allowCode", m.getSpec().allowCode && x.bundle != null);
    data.put("module.json", info.toString());
    ConfigMap cm =
        configMap(
            "ssp-module-" + name + "-experience",
            SYSTEM_NAMESPACE,
            data,
            Map.of(LABEL_EXPERIENCE, "true"),
            m);
    if (x.bundle != null && a.has(x.bundle) && m.getSpec().allowCode) {
      cm.setBinaryData(
          Map.of(
              "bundle.js",
              java.util.Base64.getEncoder()
                  .encodeToString(a.files().get(Artifact.normalize(x.bundle)))));
      s.bundle = true;
    }
    apply.apply(client, cm);
    s.views = views.size();
    s.forms = forms.size();
    return s;
  }

  private static String joinDocuments(Artifact a, List<String> paths) {
    StringBuilder sb = new StringBuilder();
    for (String p : paths) {
      if (!sb.isEmpty()) {
        sb.append("\n---\n");
      }
      sb.append("# from ").append(p).append('\n').append(a.text(p));
    }
    return sb.toString();
  }

  // ---- Removal
  // ---------------------------------------------------------------------------------------

  /** Removes everything the module manager created for the module, in reverse order. */
  public void remove(Module m, ModuleDefinition def, Artifact a) {
    String name = m.getMetadata().getName();
    var byModule = Map.of(Constants.LABEL_MODULE, name);
    client
        .configMaps()
        .inNamespace(SYSTEM_NAMESPACE)
        .withName("ssp-module-" + name + "-experience")
        .delete();
    if (def != null && a != null) {
      for (String path : a.expand(def.getSpec().platform.kinds)) {
        for (HasMetadata o : load(a.text(path))) {
          Apply.resource(client, o).delete();
        }
      }
      List<ModuleDefinitionSpec.AddOn> all = new ArrayList<>(def.getSpec().planes.data.addOns);
      all.addAll(def.getSpec().planes.build.addOns);
      for (ModuleDefinitionSpec.AddOn addOn : all) {
        String text = a.text(addOn.template);
        if (text != null) {
          for (HasMetadata o : load(text)) {
            Apply.resource(client, o).delete();
          }
        }
        if (!addOn.clusterTypes.isEmpty()) {
          client
              .genericKubernetesResources("cluster.open-cluster-management.io/v1beta1", "Placement")
              .inNamespace(ADDONS_NAMESPACE)
              .withName("ssp-module-" + name + "-" + addOn.name)
              .delete();
        }
      }
    }
    client.resources(RenderHook.class).withLabels(byModule).delete();
    client.resources(ExtensionSchema.class).withLabels(byModule).delete();
    client.resources(NoticeSource.class).withLabels(byModule).delete();
    client
        .genericKubernetesResources("helm.toolkit.fluxcd.io/v2", "HelmRelease")
        .inNamespace(namespace(name))
        .withName(name)
        .delete();
    client
        .genericKubernetesResources("source.toolkit.fluxcd.io/v1", "OCIRepository")
        .inNamespace(namespace(name))
        .withName(name)
        .delete();
    if (def != null) {
      List<String> keep = def.getSpec().uninstall.keep;
      for (String crd : def.getSpec().planes.control.crds) {
        if (!keep.contains(crd)) {
          client.apiextensions().v1().customResourceDefinitions().withName(crd).delete();
        }
      }
    }
  }

  /** The namespace goes last, once Helm has uninstalled the release. */
  public boolean releaseGone(String module) {
    return client
            .genericKubernetesResources("helm.toolkit.fluxcd.io/v2", "HelmRelease")
            .inNamespace(namespace(module))
            .withName(module)
            .get()
        == null;
  }

  public void deleteNamespace(String module) {
    client.namespaces().withName(namespace(module)).delete();
  }

  // ---- Helpers
  // ---------------------------------------------------------------------------------------

  List<HasMetadata> load(String yaml) {
    return client.load(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8))).items();
  }

  private void copySecret(String fromNs, String from, String toNs, String to, String module) {
    Secret s = client.secrets().inNamespace(fromNs).withName(from).get();
    if (s == null) {
      return;
    }
    apply.apply(
        client,
        new SecretBuilder()
            .withNewMetadata()
            .withName(to)
            .withNamespace(toNs)
            .withLabels(Map.of(Constants.LABEL_MODULE, module))
            .endMetadata()
            .withType(s.getType())
            .withData(s.getData())
            .build());
  }

  private static void label(HasMetadata o, String module, Module m) {
    Map<String, String> labels =
        new LinkedHashMap<>(
            o.getMetadata().getLabels() == null ? Map.of() : o.getMetadata().getLabels());
    labels.put(Constants.LABEL_MODULE, module);
    o.getMetadata().setLabels(labels);
    if (o.getMetadata().getNamespace() == null) {
      // Cluster-scoped objects are owned by the (cluster-scoped) Module and go with it.
      o.getMetadata().setOwnerReferences(List.of(owner(m)));
    }
  }

  private static ConfigMap configMap(
      String name, String ns, Map<String, String> data, Map<String, String> labels, Module m) {
    Map<String, String> all = new LinkedHashMap<>(labels);
    all.put(Constants.LABEL_MODULE, m.getMetadata().getName());
    return new ConfigMapBuilder()
        .withNewMetadata()
        .withName(name)
        .withNamespace(ns)
        .withLabels(all)
        .endMetadata()
        .withData(data)
        .build();
  }

  static io.fabric8.kubernetes.api.model.ObjectMeta meta(String name, String ns, Module m) {
    ObjectMetaBuilder b =
        new ObjectMetaBuilder()
            .withName(name)
            .withLabels(Map.of(Constants.LABEL_MODULE, m.getMetadata().getName()));
    if (ns != null) {
      b.withNamespace(ns);
    } else {
      b.withOwnerReferences(owner(m));
    }
    return b.build();
  }

  static OwnerReference owner(Module m) {
    return new OwnerReferenceBuilder()
        .withApiVersion(m.getApiVersion() == null ? "ssp.io/v1alpha1" : m.getApiVersion())
        .withKind("Module")
        .withName(m.getMetadata().getName())
        .withUid(m.getMetadata().getUid())
        .build();
  }

  static JsonNode readTree(String text, String path) {
    if (text == null) {
      throw new IllegalArgumentException(path + " is not in the artifact");
    }
    try {
      return YAML.readTree(text);
    } catch (java.io.IOException e) {
      throw new IllegalArgumentException(path + ": " + e.getMessage(), e);
    }
  }
}
