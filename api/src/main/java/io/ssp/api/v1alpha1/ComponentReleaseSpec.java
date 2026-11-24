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

  @JsonPropertyDescription("Each endpoint type the workload's endpoints use, at release time.")
  public List<FrozenTrait> endpointTypes;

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

  @JsonPropertyDescription(
      "How the image was built (the component's spec.build at release time). Production rebuilds"
          + " sourceCommit with it. Not part of the release's name.")
  public ComponentSpec.Build build;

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
}
