package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value =
        "(has(self.creates) && size(self.creates) > 0) || (has(self.patches) && size(self.patches) > 0)",
    message = "a trait must create or patch at least one object")
public class ClusterTraitSpec {

  @JsonPropertyDescription("Parameters a component sets when it adds the trait.")
  public SchemaSection parameters;

  @JsonPropertyDescription("Values a release binding may set per environment.")
  public SchemaSection environmentConfigs;

  @Size(max = 32)
  @JsonPropertyDescription("CEL rules checked before rendering.")
  public List<TemplateValidation> validations;

  @Size(max = 32)
  @JsonPropertyDescription("Objects the trait adds.")
  public List<ResourceTemplate> creates;

  @Size(max = 32)
  @JsonPropertyDescription("JSON patches to objects the component type rendered.")
  public List<TraitPatch> patches;
}
