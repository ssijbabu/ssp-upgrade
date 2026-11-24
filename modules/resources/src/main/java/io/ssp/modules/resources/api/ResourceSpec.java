package io.ssp.modules.resources.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.ValidationRule;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "self.type == oldSelf.type && self.environment == oldSelf.environment",
    message = "type and environment cannot change; create another Resource")
public class ResourceSpec {

  @Required
  @JsonPropertyDescription("The ClusterResourceType, for example postgres.")
  public String type;

  @Required
  @JsonPropertyDescription("The environment it lives in.")
  public String environment;

  @PreserveUnknownFields
  @JsonPropertyDescription("Values for the type's parameter schema.")
  public JsonNode parameters;

  @Pattern("^(Delete|Retain)$")
  @JsonPropertyDescription(
      "What happens to the delivered objects (and their data) when the Resource is deleted:"
          + " Delete (default) or Retain (left on the clusters, no longer managed).")
  public String deletionPolicy;
}
