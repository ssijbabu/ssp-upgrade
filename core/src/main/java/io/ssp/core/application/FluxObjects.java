package io.ssp.core.application;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.ServiceAccount;
import io.fabric8.kubernetes.api.model.ServiceAccountBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
import io.fabric8.kubernetes.api.model.rbac.RoleBindingBuilder;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.ApplicationSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Flux objects for an application's own repository (plan week 7, KEP "Git, Flux and Promotion"): a
 * {@code GitRepository} and a {@code Kustomization}, both named {@code application}, in {@code
 * app-<application>}, applied as the ServiceAccount {@code flux-application}, which may write only
 * components, workloads and release bindings in that namespace.
 */
public final class FluxObjects {

  public static final String NAME = "application";
  public static final String SERVICE_ACCOUNT = "flux-application";

  /** ClusterRole bound to {@link #SERVICE_ACCOUNT} in the application namespace (config/rbac). */
  public static final String ROLE = "ssp-flux-application";

  public static final ResourceDefinitionContext GIT_REPOSITORY_CONTEXT =
      new ResourceDefinitionContext.Builder()
          .withGroup("source.toolkit.fluxcd.io")
          .withVersion("v1")
          .withKind("GitRepository")
          .withPlural("gitrepositories")
          .withNamespaced(true)
          .build();
  public static final ResourceDefinitionContext KUSTOMIZATION_CONTEXT =
      new ResourceDefinitionContext.Builder()
          .withGroup("kustomize.toolkit.fluxcd.io")
          .withVersion("v1")
          .withKind("Kustomization")
          .withPlural("kustomizations")
          .withNamespaced(true)
          .build();

  private FluxObjects() {}

  public static ResourceDefinitionContext contextFor(GenericKubernetesResource r) {
    return switch (r.getKind()) {
      case "GitRepository" -> GIT_REPOSITORY_CONTEXT;
      case "Kustomization" -> KUSTOMIZATION_CONTEXT;
      default -> null;
    };
  }

  public static ServiceAccount serviceAccount(Application app) {
    return new ServiceAccountBuilder()
        .withNewMetadata()
        .withName(SERVICE_ACCOUNT)
        .withNamespace(ApplicationObjects.namespace(app.getMetadata().getName()))
        .withLabels(ApplicationObjects.labels(app))
        .endMetadata()
        .build();
  }

  public static RoleBinding roleBinding(Application app) {
    String ns = ApplicationObjects.namespace(app.getMetadata().getName());
    return new RoleBindingBuilder()
        .withNewMetadata()
        .withName(SERVICE_ACCOUNT)
        .withNamespace(ns)
        .withLabels(ApplicationObjects.labels(app))
        .endMetadata()
        .withNewRoleRef()
        .withApiGroup("rbac.authorization.k8s.io")
        .withKind("ClusterRole")
        .withName(ROLE)
        .endRoleRef()
        .addNewSubject()
        .withKind("ServiceAccount")
        .withName(SERVICE_ACCOUNT)
        .withNamespace(ns)
        .endSubject()
        .build();
  }

  public static GenericKubernetesResource gitRepository(Application app) {
    return gitRepository(app, null, false);
  }

  /** Secret in app-<application> with the Flux credentials of the application's Git host. */
  public static final String AUTH_SECRET = "git-host";

  /**
   * The application's GitRepository, authenticated as its Git host says (ADR-015): Azure workload
   * identity ({@code provider: azure}), a GitHub App ({@code provider: github}), or the username
   * and password in {@link #AUTH_SECRET} ({@code withSecret}). Without a host: anonymous.
   */
  public static GenericKubernetesResource gitRepository(
      Application app, io.ssp.api.git.GitHost host, boolean withSecret) {
    ApplicationSpec.Repository repo = app.getSpec().repository;
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("interval", "30s");
    spec.put("url", repo.url);
    spec.put("ref", Map.of("branch", repo.branch == null ? "main" : repo.branch));
    var auth = host == null || host.getSpec() == null ? null : host.getSpec().auth;
    if (auth != null && auth.workloadIdentity != null) {
      spec.put("provider", "azure");
    } else if (auth != null && auth.githubApp != null) {
      spec.put("provider", "github");
      spec.put("secretRef", Map.of("name", AUTH_SECRET));
    } else if (withSecret) {
      spec.put("secretRef", Map.of("name", AUTH_SECRET));
    }
    return generic(app, "source.toolkit.fluxcd.io/v1", "GitRepository", spec);
  }

  /** The Kustomization for the application's components: {@code <path>/components}. */
  public static final String COMPONENTS = "application-components";

  /** The Kustomization for the application's resources: {@code <path>/resources}. */
  public static final String RESOURCES = "application-resources";

  /** The Kustomization for one environment's bindings: {@code <path>/bindings/<environment>}. */
  public static String bindingsName(String environment) {
    return "application-" + environment;
  }

  /**
   * One Kustomization for the components and one per environment for its bindings (plan week 9):
   * Flux applies each as a unit, so a binding refused in te (not promotable yet) does not stop a
   * fix in dv. Bindings wait for the components.
   */
  public static List<GenericKubernetesResource> kustomizations(
      Application app, List<String> environments) {
    String base =
        app.getSpec().repository.path == null ? "./deploy" : app.getSpec().repository.path;
    base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    List<GenericKubernetesResource> out = new java.util.ArrayList<>();
    out.add(kustomization(app, COMPONENTS, base + "/components", null));
    // Managed resources (plan week 20): <path>/resources, one Resource per environment.
    out.add(kustomization(app, RESOURCES, base + "/resources", null));
    for (String env : environments) {
      out.add(kustomization(app, bindingsName(env), base + "/bindings/" + env, COMPONENTS));
    }
    return out;
  }

  private static GenericKubernetesResource kustomization(
      Application app, String name, String path, String dependsOn) {
    String ns = ApplicationObjects.namespace(app.getMetadata().getName());
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put("interval", "1m");
    spec.put("sourceRef", Map.of("kind", "GitRepository", "name", NAME));
    spec.put("path", path);
    spec.put("prune", true);
    // Objects without a namespace land in the application's; others are refused by the account.
    spec.put("targetNamespace", ns);
    spec.put("serviceAccountName", SERVICE_ACCOUNT);
    // Flux's health check waits for each applied object's Ready condition (SSP sets Ready and
    // observedGeneration on components and release bindings), so a degraded binding makes its
    // Kustomization not ready (plan week 8).
    spec.put("wait", true);
    spec.put("timeout", "2m");
    if (dependsOn != null) {
      spec.put("dependsOn", List.of(Map.of("name", dependsOn)));
    }
    GenericKubernetesResource k =
        generic(app, "kustomize.toolkit.fluxcd.io/v1", "Kustomization", spec);
    k.getMetadata().setName(name);
    return k;
  }

  /** Flux reports a folder that is not in the repository this way: nothing to apply. */
  public static boolean pathMissing(String message) {
    return message != null && message.contains("not found") && message.contains("path");
  }

  private static GenericKubernetesResource generic(
      Application app, String apiVersion, String kind, Map<String, Object> spec) {
    GenericKubernetesResource r = new GenericKubernetesResource();
    r.setApiVersion(apiVersion);
    r.setKind(kind);
    r.setMetadata(
        new ObjectMetaBuilder()
            .withName(NAME)
            .withNamespace(ApplicationObjects.namespace(app.getMetadata().getName()))
            .withLabels(ApplicationObjects.labels(app))
            .build());
    r.setAdditionalProperty("spec", spec);
    return r;
  }

  /**
   * Whether Flux is only re-running a Kustomization it applied before: it does on every interval,
   * and meanwhile Ready is Unknown, or False with DependencyNotReady while the Kustomization it
   * depends on re-runs. The last apply still stands, so it is neither pending nor a problem.
   */
  @SuppressWarnings("unchecked")
  public static boolean reapplying(GenericKubernetesResource k, String[] ready) {
    if (ready == null
        || k == null
        || !(k.getAdditionalProperties().get("status") instanceof Map<?, ?> m)) {
      return false;
    }
    Map<String, Object> st = (Map<String, Object>) m;
    Object applied = st.get("lastAppliedRevision");
    if (applied == null || String.valueOf(applied).isBlank()) {
      return false;
    }
    if ("Unknown".equals(ready[0])) {
      return true;
    }
    return ((List<Object>) st.getOrDefault("conditions", List.of()))
        .stream()
            .map(o -> (Map<String, Object>) o)
            .anyMatch(c ->
                "Ready".equals(c.get("type"))
                    && "False".equals(c.get("status"))
                    && "DependencyNotReady".equals(c.get("reason")));
  }

  /** The Kustomization's Ready condition as (status, message), or null. */
  @SuppressWarnings("unchecked")
  public static String[] ready(GenericKubernetesResource k) {
    if (k == null || !(k.getAdditionalProperties().get("status") instanceof Map<?, ?> st)) {
      return null;
    }
    for (Object o :
        (List<Object>) ((Map<String, Object>) st).getOrDefault("conditions", List.of())) {
      Map<String, Object> c = (Map<String, Object>) o;
      if ("Ready".equals(c.get("type"))) {
        return new String[] {String.valueOf(c.get("status")), String.valueOf(c.get("message"))};
      }
    }
    return null;
  }
}
