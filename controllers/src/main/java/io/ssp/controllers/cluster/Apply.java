package io.ssp.controllers.cluster;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.Resource;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ssp.controllers.provider.CapiObjects;
import io.ssp.controllers.registration.OcmObjects;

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
   * Cluster API and OCM objects are addressed by an explicit resource definition, so no API
   * discovery is needed.
   */
  @SuppressWarnings("unchecked")
  static <T extends HasMetadata> Resource<T> resource(KubernetesClient client, T object) {
    if (object instanceof GenericKubernetesResource generic) {
      ResourceDefinitionContext context = contextFor(generic);
      var resources = client.genericKubernetesResources(context);
      return (Resource<T>)
          (context.isNamespaceScoped()
              ? resources.inNamespace(generic.getMetadata().getNamespace()).resource(generic)
              : resources.resource(generic));
    }
    return client.resource(object);
  }

  static ResourceDefinitionContext contextFor(GenericKubernetesResource generic) {
    ResourceDefinitionContext ocm = OcmObjects.contextFor(generic);
    if (ocm != null) {
      return ocm;
    }
    ResourceDefinitionContext flux = io.ssp.controllers.application.FluxObjects.contextFor(generic);
    if (flux != null) {
      return flux;
    }
    if (generic.getApiVersion().equals("spire.spiffe.io/v1alpha1")
        && generic.getKind().equals("ClusterStaticEntry")) {
      return io.ssp.controllers.identity.IdentityObjects.CLUSTER_STATIC_ENTRY_CONTEXT;
    }
    return CapiObjects.contextFor(generic);
  }
}
