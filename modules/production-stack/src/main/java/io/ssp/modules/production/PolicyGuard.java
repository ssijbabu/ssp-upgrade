package io.ssp.modules.production;

import io.fabric8.kubernetes.api.model.Condition;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.quarkus.scheduler.Scheduled;
import io.ssp.api.git.PlatformRepositories;
import io.ssp.api.git.PlatformRepositoriesStatus;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * On the production hub, production applies only what the Git host's rules let through (ADR-015
 * decision 7): while {@code PlatformRepositories} says {@code PolicyEnforced=False}, the Flux
 * Kustomizations that apply fleet/pr/ and releases-pr (label {@value #GUARDED}) are suspended and
 * an incident says which rule is missing; once it is true again, the ones suspended here resume.
 * Unknown (no status yet) changes nothing.
 */
@ApplicationScoped
public class PolicyGuard {
  private static final Logger LOG = Logger.getLogger(PolicyGuard.class);

  static final String GUARDED = "production.ssp.io/guarded";
  static final String SUSPENDED_BY = "production.ssp.io/suspended-by";
  static final String FLUX_NAMESPACE = "flux-system";

  static final ResourceDefinitionContext KUSTOMIZATION =
      new ResourceDefinitionContext.Builder()
          .withGroup("kustomize.toolkit.fluxcd.io")
          .withVersion("v1")
          .withKind("Kustomization")
          .withPlural("kustomizations")
          .withNamespaced(true)
          .build();

  private final KubernetesClient client;

  @ConfigProperty(name = "ssp.stack", defaultValue = "np")
  String stack;

  public PolicyGuard(KubernetesClient client) {
    this.client = client;
  }

  @Scheduled(
      every = "30s",
      delayed = "20s",
      concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  void run() {
    if (!"pr".equals(stack)) {
      return;
    }
    try {
      PlatformRepositories p =
          client.resources(PlatformRepositories.class).withName(PlatformRepositories.NAME).get();
      Boolean enforced = enforced(p);
      if (enforced == null) {
        return;
      }
      List<GenericKubernetesResource> guarded =
          client
              .genericKubernetesResources(KUSTOMIZATION)
              .inNamespace(FLUX_NAMESPACE)
              .withLabel(GUARDED, "true")
              .list()
              .getItems();
      String message = message(p);
      for (GenericKubernetesResource k : guarded) {
        boolean suspended = Boolean.TRUE.equals(spec(k).get("suspend"));
        boolean ours = "policy".equals(annotations(k).get(SUSPENDED_BY));
        if (!enforced && !suspended) {
          suspend(k, true);
          LOG.warnf("suspended Kustomization %s: %s", k.getMetadata().getName(), message);
          incident(p, k.getMetadata().getName(), message);
        } else if (enforced && suspended && ours) {
          suspend(k, false);
          LOG.infof(
              "resumed Kustomization %s: the Git host's rules are in place again",
              k.getMetadata().getName());
          io.ssp.sdk.Events.normal(
              client,
              p,
              "ProductionResumed",
              "Flux applies "
                  + k.getMetadata().getName()
                  + " again: the Git host's rules are in place");
        }
      }
    } catch (RuntimeException e) {
      LOG.warnf("policy guard: %s", e.getMessage());
    }
  }

  /** True, false, or null when the provider has not said yet. */
  static Boolean enforced(PlatformRepositories p) {
    if (p == null || p.getStatus() == null || p.getStatus().conditions == null) {
      return null;
    }
    for (Condition c : p.getStatus().conditions) {
      if (PlatformRepositoriesStatus.POLICY_ENFORCED.equals(c.getType())) {
        return switch (c.getStatus()) {
          case "True" -> true;
          case "False" -> false;
          default -> null;
        };
      }
    }
    return null;
  }

  static String message(PlatformRepositories p) {
    for (Condition c : p.getStatus().conditions) {
      if (PlatformRepositoriesStatus.POLICY_ENFORCED.equals(c.getType())) {
        return c.getMessage();
      }
    }
    return "";
  }

  private void suspend(GenericKubernetesResource k, boolean suspend) {
    client
        .genericKubernetesResources(KUSTOMIZATION)
        .inNamespace(FLUX_NAMESPACE)
        .withName(k.getMetadata().getName())
        .edit(x -> {
          spec(x).put("suspend", suspend);
          Map<String, String> ann =
              x.getMetadata().getAnnotations() == null
                  ? new HashMap<>()
                  : new HashMap<>(x.getMetadata().getAnnotations());
          if (suspend) {
            ann.put(SUSPENDED_BY, "policy");
          } else {
            ann.remove(SUSPENDED_BY);
          }
          x.getMetadata().setAnnotations(ann);
          return x;
        });
  }

  /** An incident event (ADR-013 contract 10) on PlatformRepositories. */
  private void incident(PlatformRepositories p, String kustomization, String message) {
    var target = p;
    var meta = target.getMetadata();
    try {
      client
          .v1()
          .events()
          .inNamespace("default")
          .resource(
              new io.fabric8.kubernetes.api.model.EventBuilder()
                  .withNewMetadata()
                  .withGenerateName("platformrepositories-default.")
                  .withAnnotations(
                      Map.of(
                          "ssp.io/module", ProductionHooks.MODULE, "ssp.io/severity", "critical"))
                  .endMetadata()
                  .withInvolvedObject(
                      new io.fabric8.kubernetes.api.model.ObjectReferenceBuilder()
                          .withApiVersion(target.getApiVersion())
                          .withKind(target.getKind())
                          .withName(meta.getName())
                          .withUid(meta.getUid())
                          .build())
                  .withType("Warning")
                  .withReason("ProductionSuspended")
                  .withMessage(
                      truncate(
                          "Flux stopped applying "
                              + kustomization
                              + ": the Git host does not enforce the platform's rules ("
                              + message
                              + ")"))
                  .withNewSource("ssp-production-stack", null)
                  .withReportingComponent("ssp-production-stack")
                  .withFirstTimestamp(java.time.Instant.now().toString())
                  .withLastTimestamp(java.time.Instant.now().toString())
                  .withCount(1)
                  .build())
          .create();
    } catch (RuntimeException e) {
      LOG.debugf("incident not recorded: %s", e.getMessage());
    }
  }

  static String truncate(String s) {
    return s.length() > 1000 ? s.substring(0, 1000) : s;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> spec(GenericKubernetesResource k) {
    return (Map<String, Object>)
        k.getAdditionalProperties().computeIfAbsent("spec", x -> new HashMap<>());
  }

  static Map<String, String> annotations(GenericKubernetesResource k) {
    return k.getMetadata().getAnnotations() == null ? Map.of() : k.getMetadata().getAnnotations();
  }
}
