package io.ssp.controllers.registration;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** What SSP needs from a {@code ManagedCluster} and its {@code ManagedClusterAddOn}s. */
public record RegistrationStatus(
    boolean exists,
    String importStatus,
    String importReason,
    String importMessage,
    boolean joined,
    boolean available,
    Map<String, Boolean> addOnsAvailable) {

  public static final RegistrationStatus NONE =
      new RegistrationStatus(false, "Unknown", "", "", false, false, Map.of());

  public static RegistrationStatus from(
      GenericKubernetesResource managedCluster, List<GenericKubernetesResource> addOns) {
    if (managedCluster == null) {
      return NONE;
    }
    List<Map<String, Object>> conditions = conditions(managedCluster);
    Map<String, Object> imported = find(conditions, "ManagedClusterImportSucceeded");
    Map<String, Boolean> addOnHealth = new java.util.LinkedHashMap<>();
    for (GenericKubernetesResource addOn : addOns) {
      addOnHealth.put(addOn.getMetadata().getName(), isTrue(find(conditions(addOn), "Available")));
    }
    return new RegistrationStatus(
        true,
        String.valueOf(imported.getOrDefault("status", "Unknown")),
        String.valueOf(imported.getOrDefault("reason", "")),
        String.valueOf(imported.getOrDefault("message", "")),
        isTrue(find(conditions, "ManagedClusterJoined")),
        isTrue(find(conditions, "ManagedClusterConditionAvailable")),
        addOnHealth);
  }

  /** Add-ons the type requires that are missing or not yet available. */
  public List<String> unhealthyAddOns(List<String> required) {
    List<String> out = new ArrayList<>();
    for (String name : required) {
      if (!addOnsAvailable.getOrDefault(name, false)) {
        out.add(name);
      }
    }
    return out;
  }

  private static boolean isTrue(Map<String, Object> condition) {
    return "True".equals(condition.get("status"));
  }

  private static Map<String, Object> find(List<Map<String, Object>> conditions, String type) {
    return conditions.stream().filter(c -> type.equals(c.get("type"))).findFirst().orElse(Map.of());
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> conditions(GenericKubernetesResource r) {
    Object status = r.getAdditionalProperties().get("status");
    if (!(status instanceof Map<?, ?> s)) {
      return List.of();
    }
    return Optional.ofNullable(s.get("conditions"))
        .filter(List.class::isInstance)
        .map(l -> (List<Map<String, Object>>) l)
        .orElse(List.of());
  }
}
