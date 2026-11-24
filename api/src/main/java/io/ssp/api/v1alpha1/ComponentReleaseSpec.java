package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;

/** Everything needed to render the component again, exactly as it was when released. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "self == oldSelf",
    message = "a ComponentRelease cannot change; create a new one")
public class ComponentReleaseSpec {

  @Required public String component;

  @Required
  @JsonPropertyDescription("The component type at release time.")
  public FrozenType componentType;

  @JsonPropertyDescription("Each trait at release time.")
  public List<FrozenTrait> traits = new ArrayList<>();

  @PreserveUnknownFields
  @JsonPropertyDescription("The component's parameters.")
  public JsonNode parameters;

  @JsonPropertyDescription("The component's trait instances and their parameters.")
  public List<TraitInstance> traitInstances = new ArrayList<>();

  @Required
  @JsonPropertyDescription("The workload at release time.")
  public WorkloadSpec workload;

  @JsonPropertyDescription("Git commit the image was built from, when known.")
  public String sourceCommit;

  /** A copy of a ClusterComponentType's spec. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class FrozenType {
    @Required public String name;
    @Required @PreserveUnknownFields public JsonNode spec;
  }

  /** A copy of a ClusterTrait's spec. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class FrozenTrait {
    @Required public String name;
    @Required @PreserveUnknownFields public JsonNode spec;
  }

  @io.fabric8.generator.annotation.Size(max = 32)
  @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "Module sections frozen with the release: those of the component and workload, plus what modules added when the release was made (RenderHook phase Freeze).")
  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  public java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> extensions =
      new java.util.LinkedHashMap<>();
}
