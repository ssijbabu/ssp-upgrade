package io.ssp.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.util.Map;

/**
 * Writes a module's report on a core object ({@code status.extensions.<module>}, ADR-013 contract
 * 4) with server-side apply under the module's own field manager, so it never touches what core or
 * other modules own. Release bindings are the exception: modules report on them through render-hook
 * responses, and core writes them.
 */
public final class StatusExtensions {
  private StatusExtensions() {}

  public static void apply(
      KubernetesClient client, HasMetadata target, String module, Object value) {
    GenericKubernetesResource patch = new GenericKubernetesResource();
    patch.setApiVersion(target.getApiVersion());
    patch.setKind(target.getKind());
    patch.setMetadata(
        new ObjectMetaBuilder()
            .withName(target.getMetadata().getName())
            .withNamespace(target.getMetadata().getNamespace())
            .build());
    JsonNode section = value == null ? null : Extensions.tree(value);
    java.util.Map<String, Object> extensions = new java.util.LinkedHashMap<>();
    extensions.put(module, section);
    patch.setAdditionalProperty("status", Map.of("extensions", extensions));
    var ops = client.genericKubernetesResources(target.getApiVersion(), target.getKind());
    var ref =
        target.getMetadata().getNamespace() == null
            ? ops.resource(patch)
            : ops.inNamespace(target.getMetadata().getNamespace()).resource(patch);
    ref.subresource("status")
        .patch(
            new io.fabric8.kubernetes.client.dsl.base.PatchContext.Builder()
                .withPatchType(io.fabric8.kubernetes.client.dsl.base.PatchType.SERVER_SIDE_APPLY)
                .withFieldManager("ssp-module-" + module)
                .withForce(true)
                .build(),
            patch);
  }
}
