package io.ssp.sdk;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * Kinds that moved from {@code ssp.io} to a module's group in v1beta2 (migration/api-changes.md):
 * each object of the legacy kind is copied to the new group under the same name, once, and the
 * legacy object is marked {@value #MIGRATED_TO}. Nothing is deleted here: the cut-over removes the
 * legacy objects with orphan propagation after every module has migrated (cutover.md step 7).
 */
public final class GroupMigration {
  private static final Logger LOG = Logger.getLogger(GroupMigration.class);
  public static final String MIGRATED_TO = "ssp.io/migrated-to";

  private GroupMigration() {}

  /** How many objects were copied. */
  public static <T extends HasMetadata> int copy(
      KubernetesClient client,
      String legacyApiVersion,
      String kind,
      Class<T> type,
      String newApiVersion) {
    int copied = 0;
    try {
      for (GenericKubernetesResource old :
          client
              .genericKubernetesResources(legacyApiVersion, kind)
              .inAnyNamespace()
              .list()
              .getItems()) {
        Map<String, String> ann = old.getMetadata().getAnnotations();
        if (ann != null && ann.containsKey(MIGRATED_TO)) {
          continue;
        }
        ObjectNode json = Serialization.jsonMapper().valueToTree(old);
        json.put("apiVersion", newApiVersion);
        ObjectNode meta = (ObjectNode) json.get("metadata");
        for (String f :
            new String[] {
              "uid",
              "resourceVersion",
              "creationTimestamp",
              "generation",
              "managedFields",
              "selfLink"
            }) {
          meta.remove(f);
        }
        json.remove("status");
        T copy = Serialization.jsonMapper().convertValue(json, type);
        var ops = client.resources(type);
        var existing =
            old.getMetadata().getNamespace() == null
                ? ops.withName(old.getMetadata().getName()).get()
                : ops.inNamespace(old.getMetadata().getNamespace())
                    .withName(old.getMetadata().getName())
                    .get();
        if (existing == null) {
          client.resource(copy).create();
          copied++;
        }
        Map<String, String> next = new LinkedHashMap<>(ann == null ? Map.of() : ann);
        next.put(MIGRATED_TO, newApiVersion);
        var ref = client.genericKubernetesResources(legacyApiVersion, kind);
        (old.getMetadata().getNamespace() == null
                ? ref.withName(old.getMetadata().getName())
                : ref.inNamespace(old.getMetadata().getNamespace())
                    .withName(old.getMetadata().getName()))
            .edit(o -> {
              o.getMetadata().setAnnotations(next);
              return o;
            });
      }
    } catch (KubernetesClientException e) {
      if (e.getCode() != 404) {
        LOG.warnf("migration of %s %s skipped: %s", legacyApiVersion, kind, e.getMessage());
      }
    }
    if (copied > 0) {
      LOG.infof("migrated %d %s from %s to %s", copied, kind, legacyApiVersion, newApiVersion);
    }
    return copied;
  }
}
