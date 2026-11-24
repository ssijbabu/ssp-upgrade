package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "self.resources.exists(r, has(r.id) && r.id == self.workloadType)",
    message = "resources must include the workload itself: a template whose id equals workloadType")
@ValidationRule(
    value =
        "!has(self.traits) || self.traits.all(t, self.traits.exists_one(u, (has(u.instanceName) ? u.instanceName : u.name) == (has(t.instanceName) ? t.instanceName : t.name)))",
    message = "embedded traits must have unique instance names")
public class ClusterComponentTypeSpec {

  @Required
  @Size(max = 16)
  @Pattern("^(deployment|statefulset|cronjob|job)$")
  @JsonPropertyDescription("The kind of workload: deployment, statefulset, cronjob or job.")
  public String workloadType;

  @JsonPropertyDescription("Parameters a component sets once, for every environment.")
  public SchemaSection parameters;

  @JsonPropertyDescription("Values a release binding may set per environment.")
  public SchemaSection environmentConfigs;

  @Size(max = 16)
  @JsonPropertyDescription("Traits every component of this type gets.")
  public List<TraitInstance> traits;

  @Size(max = 64)
  @JsonPropertyDescription("ClusterTraits a component of this type may add.")
  public List<String> allowedTraits = new ArrayList<>();

  @Size(max = 16)
  @JsonPropertyDescription("ClusterEndpointTypes the workload's endpoints may use (plan week 17).")
  public List<String> allowedEndpointTypes;

  @Size(max = 32)
  @JsonPropertyDescription("CEL rules checked before rendering.")
  public List<TemplateValidation> validations;

  @Required
  @Size(min = 1, max = 32)
  @ValidationRule(value = "self.all(r, has(r.id))", message = "every resource needs an id")
  @ValidationRule(
      value = "self.all(r, self.exists_one(s, s.id == r.id))",
      message = "resource ids must be unique")
  @JsonPropertyDescription("Objects rendered for each component of this type.")
  public List<ResourceTemplate> resources = new ArrayList<>();
}
