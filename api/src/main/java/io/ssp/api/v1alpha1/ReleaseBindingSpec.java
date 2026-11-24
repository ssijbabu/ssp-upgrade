package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Min;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "self.environment == oldSelf.environment",
    message = "environment cannot change; create a binding for the other environment")
@ValidationRule(
    value = "has(self.component) || has(self.release)",
    message = "set release (a fixed ComponentRelease) or component (follow its latest release)")
@ValidationRule(
    value =
        "has(self.component) == has(oldSelf.component) && (!has(self.component) || self.component == oldSelf.component)",
    message = "component cannot change; create a binding for the other component")
public class ReleaseBindingSpec {

  @Required
  @Pattern(Constants.DNS_LABEL)
  public String environment;

  @Pattern("^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?$")
  @JsonPropertyDescription(
      "The Component. Without release, the binding follows the component's latest release"
          + " (typical for dv); with release, it must be that component's.")
  public String component;

  @JsonPropertyDescription("The ComponentRelease to run. Promotions pin a release.")
  public String release;

  public Overrides overrides;

  public Rollout rollout;

  @Default("Active")
  @Pattern("^(Active|Undeploy)$")
  @JsonPropertyDescription("Active runs the release; Undeploy removes it from the clusters.")
  public String state = "Active";

  /** Per-environment values. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Overrides {
    @PreserveUnknownFields
    @JsonPropertyDescription("Values for the component type's environmentConfigs schema.")
    public JsonNode parameters;

    @JsonPropertyDescription("Per-environment values for each trait, by instance name.")
    @PreserveUnknownFields
    public Map<String, JsonNode> traits;

    @Size(max = 128)
    public List<WorkloadSpec.EnvVar> env = new ArrayList<>();

    @Size(max = 32)
    @JsonPropertyDescription("Files added to, or replacing (by name) those of, the workload.")
    public List<WorkloadSpec.File> files = new ArrayList<>();
  }

  /** How the release reaches the environment's clusters (OCM rollout strategy). */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Rollout {
    @Default("All")
    @Pattern("^(All|Progressive|ProgressivePerGroup)$")
    public String type = "All";

    public Progressive progressive;
  }

  /** Settings for a progressive rollout. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Progressive {
    @Min(1)
    public Integer maxConcurrency;

    @JsonPropertyDescription("How long a cluster must stay healthy before the next one starts.")
    public String minSuccessTime;
  }

  @io.fabric8.generator.annotation.Size(max = 32)
  @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "Settings of modules, one section per module (ADR-013), validated against the module's ExtensionSchema; a section of a module that is not enabled is refused.")
  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  public java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> extensions =
      new java.util.LinkedHashMap<>();

  @io.fabric8.generator.annotation.Size(max = 16)
  @JsonPropertyDescription(
      "Conditions that must be True before the binding is Ready (ADR-013). Core sets them from the"
          + " gates enabled modules register; each module sets its own condition.")
  public java.util.List<ReadinessGate> readinessGates = new java.util.ArrayList<>();

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class ReadinessGate {
    @io.fabric8.generator.annotation.Required
    @JsonPropertyDescription("Condition type, prefixed with the module's API group.")
    public String conditionType;

    @JsonPropertyDescription("The module that sets the condition.")
    public String module;

    @JsonPropertyDescription(
        "Seconds the condition may stay unknown before the binding is Degraded.")
    public Integer timeoutSeconds;

    public ReadinessGate() {}

    public ReadinessGate(String conditionType, String module, Integer timeoutSeconds) {
      this.conditionType = conditionType;
      this.module = module;
      this.timeoutSeconds = timeoutSeconds;
    }
  }
}
