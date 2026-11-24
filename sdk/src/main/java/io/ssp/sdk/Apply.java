package io.ssp.sdk;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.Resource;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;

/**
 * Writes the objects SSP owns.
 *
 * <p>The default is server-side apply with SSP's field manager: it only sets the fields SSP owns,
 * so fields Cluster API adds (for example {@code spec.controlPlaneRef} on a {@code Cluster}) are
 * kept. Tests replace it, because the Fabric8 mock server does not implement server-side apply.
 */
@FunctionalInterface
public interface Apply {

  <T extends HasMetadata> T apply(KubernetesClient client, T object);

  static Apply serverSide(String fieldManager) {
    return new Apply() {
      @Override
      public <T extends HasMetadata> T apply(KubernetesClient client, T object) {
        return resource(client, object)
            .fieldManager(fieldManager)
            .forceConflicts()
            .serverSideApply();
      }
    };
  }

  /**
   * Objects without a Java type are addressed by a known resource definition when one is
   * registered ({@link #register}), and otherwise by API discovery from apiVersion and kind.
   */
  @SuppressWarnings("unchecked")
  static <T extends HasMetadata> Resource<T> resource(KubernetesClient client, T object) {
    if (object instanceof GenericKubernetesResource generic) {
      ResourceDefinitionContext context = contextFor(generic);
      if (context == null) {
        var byKind = client.genericKubernetesResources(generic.getApiVersion(), generic.getKind());
        return (Resource<T>)
            (generic.getMetadata().getNamespace() != null
                ? byKind.inNamespace(generic.getMetadata().getNamespace()).resource(generic)
                : byKind.resource(generic));
      }
      var resources = client.genericKubernetesResources(context);
      return (Resource<T>)
          (context.isNamespaceScoped()
              ? resources.inNamespace(generic.getMetadata().getNamespace()).resource(generic)
              : resources.resource(generic));
    }
    return client.resource(object);
  }

  /** Resource definitions by apiVersion/kind: OCM's, and what modules register at start. */
  java.util.Map<String, ResourceDefinitionContext> CONTEXTS =
      new java.util.concurrent.ConcurrentHashMap<>();

  /** Lets {@link #resource} address a kind without API discovery. */
  static void register(ResourceDefinitionContext context) {
    String apiVersion =
        context.getGroup() == null || context.getGroup().isEmpty()
            ? context.getVersion()
            : context.getGroup() + "/" + context.getVersion();
    CONTEXTS.put(apiVersion + "/" + context.getKind(), context);
  }

  /**
   * Resolvers that modules and core add for the kinds they write (Cluster API, Flux, SPIRE), so
   * those are addressed without API discovery, as before the split.
   */
  java.util.List<java.util.function.Function<GenericKubernetesResource, ResourceDefinitionContext>>
      RESOLVERS = new java.util.concurrent.CopyOnWriteArrayList<>();

  static void resolver(
      java.util.function.Function<GenericKubernetesResource, ResourceDefinitionContext> r) {
    if (!RESOLVERS.contains(r)) {
      RESOLVERS.add(r);
    }
  }

  static ResourceDefinitionContext contextFor(GenericKubernetesResource generic) {
    ResourceDefinitionContext ocm = OcmObjects.contextFor(generic);
    if (ocm != null) {
      return ocm;
    }
    for (var r : RESOLVERS) {
      ResourceDefinitionContext c = r.apply(generic);
      if (c != null) {
        return c;
      }
    }
    return CONTEXTS.get(generic.getApiVersion() + "/" + generic.getKind());
  }
}
