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

  @JsonPropertyDescription("How to build the component's image (plan week 10).")
  public Build build;

  @Default("true")
  @JsonPropertyDescription(
      "Create a ComponentRelease automatically when the component or workload changes.")
  public Boolean autoRelease = true;

  /** Where the source is and which BuildTemplate builds it. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Build {
    @Required public String template;

    @JsonPropertyDescription(
        "Git URL the build cluster can read; the application's repository when omitted.")
    public String repository;

    @JsonPropertyDescription("Folder of the source in the repository (the build context).")
    public String path;

    @JsonPropertyDescription("Branch to build on every push (default main).")
    public String branch;

    @PreserveUnknownFields
    @JsonPropertyDescription("Values for the template's parameter schema.")
    public JsonNode parameters;
  }
}
