package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(value = "self.type == oldSelf.type", message = "type cannot change")
public class ComponentSpec {

  @Required
  @JsonPropertyDescription("The ClusterComponentType.")
  public String type;

  @PreserveUnknownFields
  @JsonPropertyDescription("Values for the type's parameter schema.")
  public JsonNode parameters;

  @Size(max = 16)
  @ValidationRule(
      value =
          "self.all(t, self.exists_one(u, (has(u.instanceName) ? u.instanceName : u.name) == (has(t.instanceName) ? t.instanceName : t.name)))",
      message = "two traits have the same instance name; set instanceName on one of them")
  public List<TraitInstance> traits = new ArrayList<>();

  @Default("true")
  @JsonPropertyDescription(
      "Create a ComponentRelease automatically when the component or workload changes.")
  public Boolean autoRelease = true;

  @io.fabric8.generator.annotation.Size(max = 32)
  @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "Settings of modules, one section per module (ADR-013), validated against the module's ExtensionSchema; a section of a module that is not enabled is refused.")
  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  public java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> extensions =
      new java.util.LinkedHashMap<>();
}
