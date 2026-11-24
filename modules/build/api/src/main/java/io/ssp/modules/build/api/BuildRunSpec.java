package io.ssp.modules.build.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.ValidationRule;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(value = "self == oldSelf", message = "a BuildRun cannot change; start a new one")
@ValidationRule(
    value = "has(self.template) || (has(self.component) && has(self.revision))",
    message = "set component and revision (a build), or template (a standalone workflow)")
public class BuildRunSpec {

  @JsonPropertyDescription(
      "The Component to build (its spec.build says how, unless spec.build is set). Empty for a"
          + " standalone workflow (spec.template).")
  public String component;

  @Pattern("^[0-9a-f]{7,40}$")
  @JsonPropertyDescription("The Git commit to build. Empty for a standalone workflow.")
  public String revision;

  @JsonPropertyDescription(
      "Standalone workflow (plan week 21): run this BuildTemplate with spec.parameters, without a"
          + " component, for example to create a repository or produce a report.")
  public String template;

  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  @JsonPropertyDescription("Parameters of a standalone workflow's template.")
  public com.fasterxml.jackson.databind.JsonNode parameters;

  @JsonPropertyDescription(
      "A rebuild of this ComponentRelease (production): the image is not written to a Workload,"
          + " the binding that asked for it uses it.")
  public String release;

  @JsonPropertyDescription(
      "How to build, when there is no Component in this stack (a rebuild of an exported release).")
  public BuildSpec build;
}
