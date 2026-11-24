package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ComponentStatus extends BasicStatus {

  /** The newest ComponentRelease of this component. */
  public String latestRelease;

  @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "What modules report about this object, one section per module (ADR-013).")
  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  public java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> extensions =
      new java.util.LinkedHashMap<>();
}
