package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;

/** A trait used by a component (or embedded in a component type), with its parameters. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TraitInstance {

  @Required
  @Size(max = 63)
  @JsonPropertyDescription("The ClusterTrait.")
  public String name;

  @Pattern("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$")
  @Size(max = 63)
  @JsonPropertyDescription(
      "Distinguishes two uses of the same trait; defaults to the trait name. Used in names of"
          + " the objects the trait creates.")
  public String instanceName;

  @PreserveUnknownFields
  @JsonPropertyDescription("Values for the trait's parameter schema.")
  public JsonNode parameters;

  @PreserveUnknownFields
  @JsonPropertyDescription("Per-environment values (only on component types: embedded traits).")
  public JsonNode environmentConfigs;

  public TraitInstance() {}

  public TraitInstance(String name, JsonNode parameters) {
    this.name = name;
    this.parameters = parameters;
  }

  /** The instance name, defaulting to the trait name. */
  public String instance() {
    return instanceName == null || instanceName.isBlank() ? name : instanceName;
  }
}
