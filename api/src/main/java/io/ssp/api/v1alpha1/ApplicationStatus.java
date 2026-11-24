package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApplicationStatus extends BasicStatus {

  /** The hub namespace, {@code app-<name>}. */
  public String namespace;

  /** Cluster sets bound into the namespace. */
  public List<String> boundClusterSets = new ArrayList<>();

  /** Clusters the application's namespace was rendered on. */
  public List<String> clusters = new ArrayList<>();

  @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "What modules report about this object, one section per module (ADR-013).")
  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  public java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> extensions =
      new java.util.LinkedHashMap<>();
}
