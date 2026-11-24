package io.ssp.sdk;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.util.List;
import java.util.function.Function;

/**
 * Policy attachment (ADR-013 contract 2): module resources that point at a core object with {@code
 * spec.targetRef}. One policy of a kind per target; the oldest wins and the others are reported as
 * conflicted by the module.
 */
public final class Policies {
  private Policies() {}

  /**
   * Target of a policy: kind and name (core kinds are cluster-scoped or in the policy's namespace).
   */
  public record TargetRef(String group, String kind, String name) {}

  /** The policy for the target, or null. */
  public static <P extends HasMetadata> P forTarget(
      KubernetesClient client,
      Class<P> type,
      Function<P, TargetRef> ref,
      String kind,
      String name) {
    List<P> matching =
        client.resources(type).inAnyNamespace().list().getItems().stream()
            .filter(p -> {
              TargetRef r = ref.apply(p);
              return r != null && kind.equals(r.kind()) && name.equals(r.name());
            })
            .sorted(
                java.util.Comparator.comparing(p ->
                    p.getMetadata().getCreationTimestamp() == null
                        ? ""
                        : p.getMetadata().getCreationTimestamp()))
            .toList();
    return matching.isEmpty() ? null : matching.getFirst();
  }
}
