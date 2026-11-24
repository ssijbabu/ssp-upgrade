package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApplicationTypeSpec {

  @JsonPropertyDescription("Per-environment values, for example quota sizes.")
  public SchemaSection environmentConfigs;

  @Required
  @Size(min = 1, max = 32)
  @ValidationRule(value = "self.all(r, has(r.id))", message = "every resource needs an id")
  @ValidationRule(
      value = "self.all(r, self.exists_one(s, s.id == r.id))",
      message = "resource ids must be unique")
  @JsonPropertyDescription(
      "Objects rendered into the application's namespace on each cluster. The namespace itself"
          + " and the executor ServiceAccount are added by SSP.")
  public List<ResourceTemplate> resources = new ArrayList<>();
}
